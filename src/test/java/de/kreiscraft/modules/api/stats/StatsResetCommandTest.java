package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.kreiscraft.testsupport.RecordingMessageService;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class StatsResetCommandTest {

    private static final String PERMISSION = "kreiscraft.api.stats.reset";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:00Z"));
    private final RecordingMessageService messages = new RecordingMessageService();
    private StatsReset reset;
    private StatsReset available;
    private CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeEach
    void setUp() {
        reset = mock(StatsReset.class);
        when(reset.start(any())).thenReturn(true);
        available = reset;
        ResetConfirmations confirmations = new ResetConfirmations(clock, Duration.ofSeconds(30));
        dispatcher = new CommandDispatcher<>();
        dispatcher.getRoot().addChild(StatsCommand.build(
                List.of(new ResetSubcommand(() -> available, confirmations, messages))));
    }

    private CommandSourceStack console() {
        return source(mock(ConsoleCommandSender.class), "CONSOLE", true);
    }

    private CommandSourceStack player(String name, boolean permitted) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.nameUUIDFromBytes(name.getBytes()));
        return source(player, name, permitted);
    }

    private CommandSourceStack source(CommandSender sender, String name, boolean permitted) {
        CommandSourceStack source = mock(CommandSourceStack.class);
        when(source.getSender()).thenReturn(sender);
        when(sender.getName()).thenReturn(name);
        when(sender.hasPermission(PERMISSION)).thenReturn(permitted);
        return source;
    }

    @Test
    void withoutThePermissionNothingIsAvailable() {
        CommandSourceStack nobody = player("Mallory", false);

        assertThatThrownBy(() -> dispatcher.execute("stats reset", nobody))
                .isInstanceOf(CommandSyntaxException.class);
        assertThatThrownBy(() -> dispatcher.execute("stats reset confirm", nobody))
                .isInstanceOf(CommandSyntaxException.class);
        assertThatThrownBy(() -> dispatcher.execute("stats", nobody)).isInstanceOf(CommandSyntaxException.class);
        verify(reset, never()).start(any());
    }

    @Test
    void theRootIsHiddenFromSendersWhoMayUseNoSubcommand() {
        assertThat(dispatcher.getRoot().getChild("stats").canUse(player("Mallory", false))).isFalse();
        assertThat(dispatcher.getRoot().getChild("stats").canUse(player("Admin", true))).isTrue();
    }

    @Test
    void resetOnItsOwnOnlyShowsWhatWillBeWipedAndStartsNothing() throws Exception {
        dispatcher.execute("stats reset", player("Admin", true));

        assertThat(messages.sentKeys).containsExactly("api.stats-reset-preview");
        verify(reset, never()).start(any());
    }

    @Test
    void confirmWithoutAskingFirstDoesNothing() throws Exception {
        dispatcher.execute("stats reset confirm", player("Admin", true));

        assertThat(messages.sentKeys).containsExactly("api.stats-reset-not-confirmed");
        verify(reset, never()).start(any());
    }

    @Test
    void confirmWithinThirtySecondsRunsTheReset() throws Exception {
        CommandSourceStack admin = player("Admin", true);
        dispatcher.execute("stats reset", admin);
        clock.advance(Duration.ofSeconds(29));

        dispatcher.execute("stats reset confirm", admin);

        verify(reset).start(any());
        assertThat(messages.sentKeys).containsExactly("api.stats-reset-preview", "api.stats-reset-started");
    }

    @Test
    void confirmAfterThirtySecondsIsRefused() throws Exception {
        CommandSourceStack admin = player("Admin", true);
        dispatcher.execute("stats reset", admin);
        clock.advance(Duration.ofSeconds(31));

        dispatcher.execute("stats reset confirm", admin);

        verify(reset, never()).start(any());
        assertThat(messages.sentKeys).last().isEqualTo("api.stats-reset-not-confirmed");
    }

    @Test
    void anotherSenderCannotConfirmSomeoneElsesReset() throws Exception {
        dispatcher.execute("stats reset", player("Admin", true));

        dispatcher.execute("stats reset confirm", player("Other", true));

        verify(reset, never()).start(any());
        assertThat(messages.sentKeys).last().isEqualTo("api.stats-reset-not-confirmed");
    }

    @Test
    void theConsoleCanResetToo() throws Exception {
        CommandSourceStack console = console();
        dispatcher.execute("stats reset", console);

        dispatcher.execute("stats reset confirm", console);

        verify(reset).start(any());
    }

    @Test
    void aSecondResetWhileOneRunsIsRefused() throws Exception {
        CommandSourceStack admin = player("Admin", true);
        when(reset.isRunning()).thenReturn(true);

        dispatcher.execute("stats reset", admin);
        assertThat(messages.sentKeys).containsExactly("api.stats-reset-running");

        when(reset.isRunning()).thenReturn(false);
        dispatcher.execute("stats reset", admin);
        when(reset.start(any())).thenReturn(false);
        dispatcher.execute("stats reset confirm", admin);

        assertThat(messages.sentKeys).last().isEqualTo("api.stats-reset-running");
    }

    @Test
    void whenStatsAreUnavailableTheSenderIsToldSo() throws Exception {
        available = null;

        dispatcher.execute("stats reset", player("Admin", true));

        assertThat(messages.sentKeys).containsExactly("api.stats-reset-unavailable");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theReportTellsTheCountAndNamesTheFailures() throws Exception {
        CommandSourceStack admin = player("Admin", true);
        dispatcher.execute("stats reset", admin);
        dispatcher.execute("stats reset confirm", admin);
        ArgumentCaptor<Consumer<StatsReset.Report>> done = ArgumentCaptor.forClass(Consumer.class);
        verify(reset).start(done.capture());
        messages.sentKeys.clear();
        messages.sent.clear();

        done.getValue().accept(new StatsReset.Report(Path.of("stats-backup-1.db"), 12, List.of("Alice", "Bob"), null));

        assertThat(messages.sentKeys).containsExactly("api.stats-reset-done", "api.stats-reset-failures");
        assertThat(messages.sent.get(0)).contains("12").contains("stats-backup-1.db");
        assertThat(messages.sent.get(1)).contains("Alice, Bob");
    }

    @Test
    @SuppressWarnings("unchecked")
    void anAbortedResetReportsTheError() throws Exception {
        CommandSourceStack admin = player("Admin", true);
        dispatcher.execute("stats reset", admin);
        dispatcher.execute("stats reset confirm", admin);
        ArgumentCaptor<Consumer<StatsReset.Report>> done = ArgumentCaptor.forClass(Consumer.class);
        verify(reset).start(done.capture());
        messages.sentKeys.clear();
        messages.sent.clear();

        done.getValue().accept(new StatsReset.Report(null, 0, List.of(), "backup failed: disk full"));

        assertThat(messages.sentKeys).containsExactly("api.stats-reset-error");
        assertThat(messages.sent.get(0)).contains("backup failed: disk full");
    }
}
