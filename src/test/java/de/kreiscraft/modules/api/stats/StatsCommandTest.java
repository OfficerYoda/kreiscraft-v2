package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.testsupport.MockScheduler;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsCommandTest {

    private static final UUID BOB = new UUID(0, 2);

    @TempDir
    Path dir;

    private final MockScheduler scheduler = new MockScheduler();
    private StatsStore store;
    private StatsSnapshotHolder holder;
    private StatsService service;
    private MessageService messages;
    private CommandSender admin;
    private CommandDispatcher<CommandSourceStack> dispatcher;
    private boolean permitted = true;

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        holder = new StatsSnapshotHolder();
        service = new StatsService(store, holder, Set.of(), Runnable::run, Clock.systemUTC(),
                Logger.getLogger("test"), scheduler, StatsService.DEFAULT_REBUILD_DELAY);
        service.initialize(Set.of());
        service.playersRefreshed(List.of(
                new PlayerRefresh(new UUID(0, 1), "Alice", 1_000L, 2_000L, StatsReading.of(Map.of())),
                new PlayerRefresh(BOB, "Bob", 1_000L, 2_000L, StatsReading.of(Map.of()))));
        service.sweepFinished();
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
        messages = mock(MessageService.class);
        admin = mock(CommandSender.class);
        when(admin.hasPermission(StatsVisibilityCommand.PERMISSION)).thenAnswer(i -> permitted);
        dispatcher = new CommandDispatcher<>();
        dispatcher.getRoot().addChild(
                StatsCommand.build(() -> service, messages, new MockScheduler(), mock(Server.class)));
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private CommandSourceStack source() {
        CommandSourceStack source = mock(CommandSourceStack.class);
        when(source.getSender()).thenReturn(admin);
        return source;
    }

    private void run(String command) throws CommandSyntaxException {
        dispatcher.execute(command, source());
    }

    private List<String> names() {
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
        return holder.current().summaries().stream().map(PlayerSummary::name).toList();
    }

    @Test
    void hideAndUnhideByNameTakeEffectWithTheNextRebuildAndReportBack() throws Exception {
        run("stats hide Bob");

        assertThat(names()).containsExactly("Alice");
        verify(messages).send(admin, "api.stats-hidden", "player", "Bob");

        run("stats unhide bob");

        assertThat(names()).containsExactly("Alice", "Bob");
        verify(messages).send(admin, "api.stats-unhidden", "player", "Bob");
    }

    @Test
    void aUuidWorksLikeAName() throws Exception {
        run("stats hide " + BOB);

        assertThat(names()).containsExactly("Alice");
    }

    @Test
    void repeatingTheSameCommandSaysThereIsNothingToDo() throws Exception {
        run("stats hide Bob");
        run("stats hide Bob");
        run("stats unhide Alice");

        verify(messages).send(admin, "api.stats-already-hidden", "player", "Bob");
        verify(messages).send(admin, "api.stats-not-hidden", "player", "Alice");
    }

    @Test
    void anUnknownPlayerIsReported() throws Exception {
        run("stats hide Nobody");

        verify(messages).send(admin, "api.stats-unknown-player", "player", "Nobody");
        assertThat(names()).containsExactly("Alice", "Bob");
    }

    @Test
    void withoutThePermissionTheSubcommandsDoNotExist() {
        permitted = false;

        assertThatThrownBy(() -> run("stats hide Bob")).isInstanceOf(CommandSyntaxException.class);
        assertThat(names()).containsExactly("Alice", "Bob");
        verify(messages, never()).send(org.mockito.ArgumentMatchers.any(CommandSender.class),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.<Object>any());
    }

    @Test
    void whileTheFeatureIsUnavailableTheSenderIsToldSo() throws Exception {
        dispatcher = new CommandDispatcher<>();
        dispatcher.getRoot().addChild(StatsCommand.build(() -> null, messages, new MockScheduler(),
                mock(Server.class)));

        run("stats hide Bob");

        verify(messages).send(admin, "api.stats-unavailable");
    }
}
