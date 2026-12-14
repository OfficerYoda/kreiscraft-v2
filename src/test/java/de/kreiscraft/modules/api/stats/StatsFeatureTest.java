package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.event.EventBus;
import de.kreiscraft.testsupport.MockScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.ArgumentCaptor;

class StatsFeatureTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    @TempDir
    Path dir;

    private Server server;
    private EventBus events;
    private MockScheduler scheduler;
    private StatsFeature feature;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        server = mock(Server.class);
        when(server.getOnlinePlayers()).thenReturn(List.of());
        when(server.getOfflinePlayers()).thenReturn(new org.bukkit.OfflinePlayer[0]);
        events = mock(EventBus.class);
        scheduler = new MockScheduler();
    }

    @AfterEach
    void tearDown() {
        if (feature != null) {
            feature.stop();
        }
        MockBukkit.unmock();
    }

    private StatsFeature start(StatsConfig config) {
        feature = StatsFeature.start(config, dir, server, scheduler, events, Logger.getLogger("test"),
                Clock.fixed(NOW, ZoneOffset.UTC));
        return feature;
    }

    private static StatsConfig config(boolean enabled) {
        return new StatsConfig(enabled, 0, 0, 0, null, null);
    }

    private static Player player(UUID uuid, String name, long firstPlayed, int ticks, int deaths) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getName()).thenReturn(name);
        when(player.getFirstPlayed()).thenReturn(firstPlayed);
        when(player.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(ticks);
        when(player.getStatistic(Statistic.DEATHS)).thenReturn(deaths);
        return player;
    }

    /** Runs the startup sweep, which is what makes the stats ready. */
    private void finishStartupSweep() throws Exception {
        scheduler.advance(java.time.Duration.ofMillis(50));
        publishPendingSnapshot();
    }

    /** Lets the writer finish, then the debounce delay pass and the rebuild it triggers run. */
    private void publishPendingSnapshot() throws Exception {
        feature.awaitIdle();
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
        feature.awaitIdle();
    }

    private Listener registeredListener() {
        ArgumentCaptor<Listener> captor = ArgumentCaptor.forClass(Listener.class);
        verify(events, atLeastOnce()).register(captor.capture());
        return captor.getAllValues().stream().filter(StatsCollector.class::isInstance).findFirst().orElseThrow();
    }

    @Test
    void disabledNeverOpensTheDatabaseOrRegistersListeners() {
        start(config(false));

        assertThat(dir.resolve("stats.db")).doesNotExist();
        assertThat(feature.snapshots().current()).isNull();
        assertThat(feature.store()).isNull();
        verify(events, never()).register(any());
    }

    @Test
    void freshDatabaseBecomesReadyWithAnEmptyRoster() throws Exception {
        start(config(true));
        feature.awaitIdle();
        assertThat(feature.snapshots().current()).isNull();
        finishStartupSweep();

        assertThat(dir.resolve("stats.db")).exists();
        assertThat(feature.snapshots().current()).isNotNull();
        assertThat(feature.snapshots().current().summaries()).isEmpty();
    }

    @Test
    void aNewerDatabaseDisablesStatsWithoutTouchingTheFile() throws Exception {
        Path file = dir.resolve("stats.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            c.createStatement().execute("CREATE TABLE future (x)");
            c.createStatement().execute("PRAGMA user_version = 99");
        }
        byte[] before = Files.readAllBytes(file);

        start(config(true));

        assertThat(feature.snapshots().current()).isNull();
        assertThat(feature.store()).isNull();
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
        verify(events, never()).register(any());
    }

    @Test
    void joinedAndQuitPlayerIsStoredWithPlaytimeDeathsAndLastSeen() throws Exception {
        start(config(true));
        finishStartupSweep();
        Listener listener = registeredListener();
        UUID uuid = new UUID(0, 1);
        Player alice = player(uuid, "Alice", 1_000L, 72_000, 3);

        PlayerJoinEvent join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(alice);
        ((StatsCollector) listener).onJoin(join);
        publishPendingSnapshot();
        PlayerSummary online = feature.snapshots().current().summaries().getFirst();
        assertThat(online.online()).isTrue();
        assertThat(online.lastSeenAt()).isNull();

        PlayerQuitEvent quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(alice);
        ((StatsCollector) listener).onQuit(quit);
        publishPendingSnapshot();

        PlayerSummary offline = feature.snapshots().current().summaries().getFirst();
        assertThat(offline.name()).isEqualTo("Alice");
        assertThat(offline.online()).isFalse();
        assertThat(offline.lastSeenAt()).isEqualTo(NOW.toString());
        assertThat(offline.playtimeSeconds()).isEqualTo(3600L);
        assertThat(offline.deaths()).isEqualTo(3);
    }

    @Test
    void playersOnlineWhenTheFeatureStartsAreListedAsOnline() throws Exception {
        Player bob = player(new UUID(0, 2), "Bob", 2_000L, 0, 0);
        doReturn(List.of(bob)).when(server).getOnlinePlayers();

        start(config(true));
        finishStartupSweep();

        assertThat(feature.snapshots().current().summaries()).extracting(PlayerSummary::name).containsExactly("Bob");
        assertThat(feature.snapshots().current().summaries().getFirst().online()).isTrue();
    }

    @Test
    void firstJoinFallsBackToNowWhenBukkitHasNoFirstPlayedTime() throws Exception {
        start(config(true));
        finishStartupSweep();
        StatsCollector collector = (StatsCollector) registeredListener();

        collector.playerOnline(player(new UUID(0, 3), "Carol", 0L, 0, 0));
        feature.awaitIdle();

        assertThat(feature.store().loadPlayers().getFirst().firstJoinedAt()).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void stopCancelsAPendingSnapshotRebuild() throws Exception {
        start(config(true));
        finishStartupSweep();
        StatsCollector collector = (StatsCollector) registeredListener();
        collector.playerOnline(player(new UUID(0, 3), "Carol", 0L, 0, 0));
        feature.awaitIdle();
        long pendingBeforeStop = scheduler.pendingTasks();

        feature.stop();

        assertThat(pendingBeforeStop).isPositive();
        assertThat(scheduler.pendingTasks()).isZero();
        assertThat(feature.snapshots().current()).isNull();
    }

    @Test
    void stopMakesTheEndpointsUnavailableAgain() throws Exception {
        start(config(true));
        finishStartupSweep();

        feature.stop();

        assertThat(feature.snapshots().current()).isNull();
        assertThat(feature.store()).isNull();
    }
}
