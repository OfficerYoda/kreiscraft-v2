package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.event.EventBus;
import de.kreiscraft.testsupport.MockScheduler;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

class StatsRefreshBansTest {

    private static final Duration TICK = Duration.ofMillis(50);

    @TempDir
    Path dir;

    private Server server;
    private MockScheduler scheduler;
    private StatsFeature feature;
    private OfflinePlayer alice;
    private OfflinePlayer bob;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        server = mock(Server.class);
        when(server.getOnlinePlayers()).thenReturn(List.of());
        alice = offline(1, "Alice");
        bob = offline(2, "Bob");
        doReturn(new OfflinePlayer[] {alice, bob}).when(server).getOfflinePlayers();
        scheduler = new MockScheduler();
    }

    @AfterEach
    void tearDown() {
        feature.stop();
        MockBukkit.unmock();
    }

    private static OfflinePlayer offline(int n, String name) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(new UUID(0, n));
        when(player.getName()).thenReturn(name);
        when(player.hasPlayedBefore()).thenReturn(true);
        when(player.getFirstPlayed()).thenReturn(1_000L);
        when(player.getLastSeen()).thenReturn(5_000L);
        return player;
    }

    private void ban(OfflinePlayer... banned) {
        for (OfflinePlayer player : banned) {
            when(player.isBanned()).thenReturn(true);
        }
        when(server.getBannedPlayers()).thenReturn(Set.of(banned));
    }

    private void start() {
        feature = StatsFeature.start(new StatsConfig(true, 60, 5, 24, null, null), dir, server, scheduler,
                mock(EventBus.class), Logger.getLogger("test"),
                Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC));
    }

    private void pass(Duration duration) throws Exception {
        scheduler.advance(duration);
        feature.awaitIdle();
    }

    private List<String> names() throws Exception {
        pass(StatsService.DEFAULT_REBUILD_DELAY);
        return feature.snapshots().current().summaries().stream().map(PlayerSummary::name).toList();
    }

    @Test
    void aPlayerBannedAtStartupIsNotInTheFirstSnapshot() throws Exception {
        ban(bob);
        start();

        pass(TICK);

        assertThat(names()).containsExactly("Alice");
    }

    @Test
    void bansAndUnbansAreFollowedOnTheNextRefresh() throws Exception {
        start();
        pass(TICK);
        assertThat(names()).containsExactly("Alice", "Bob");

        ban(alice);
        pass(Duration.ofSeconds(60));
        assertThat(names()).containsExactly("Bob");

        when(alice.isBanned()).thenReturn(false);
        when(server.getBannedPlayers()).thenReturn(Set.of());
        pass(Duration.ofSeconds(60));
        assertThat(names()).containsExactly("Alice", "Bob");
    }
}
