package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.event.EventBus;
import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.testsupport.MockScheduler;
import io.javalin.Javalin;
import io.javalin.json.JavalinJackson;
import io.javalin.testtools.JavalinTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

class StatsRefreshTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final Duration TICK = Duration.ofMillis(50);

    @TempDir
    Path dir;

    private Server server;
    private MockScheduler scheduler;
    private StatsFeature feature;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        server = mock(Server.class);
        when(server.getOnlinePlayers()).thenReturn(List.of());
        when(server.getOfflinePlayers()).thenReturn(new OfflinePlayer[0]);
        scheduler = new MockScheduler();
    }

    @AfterEach
    void tearDown() {
        if (feature != null) {
            feature.stop();
        }
        MockBukkit.unmock();
    }

    private StatsFeature start(int refreshSeconds, int batchSize, int sweepHours) {
        feature = StatsFeature.start(new StatsConfig(true, refreshSeconds, batchSize, sweepHours, null, null), dir,
                server, scheduler, mock(EventBus.class), Logger.getLogger("test"), Clock.fixed(NOW, ZoneOffset.UTC));
        return feature;
    }

    private void tick(int ticks) throws Exception {
        for (int i = 0; i < ticks; i++) {
            scheduler.advance(TICK);
            feature.awaitIdle();
        }
    }

    private void pass(Duration duration) throws Exception {
        scheduler.advance(duration);
        feature.awaitIdle();
    }

    /** Lets the debounce delay pass so the snapshot reflects every write so far. */
    private void settle() throws Exception {
        pass(StatsService.DEFAULT_REBUILD_DELAY);
    }

    private static OfflinePlayer offline(int n, String name, int ticks, int deaths) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(new UUID(0, n));
        when(player.getName()).thenReturn(name);
        when(player.hasPlayedBefore()).thenReturn(true);
        when(player.isOnline()).thenReturn(false);
        when(player.getFirstPlayed()).thenReturn(1_000L);
        when(player.getLastSeen()).thenReturn(5_000L);
        when(player.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(ticks);
        when(player.getStatistic(Statistic.DEATHS)).thenReturn(deaths);
        return player;
    }

    private static Player online(int n, String name, int ticks, int deaths) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(new UUID(0, n));
        when(player.getName()).thenReturn(name);
        when(player.hasPlayedBefore()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(player.getFirstPlayed()).thenReturn(1_000L);
        when(player.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(ticks);
        when(player.getStatistic(Statistic.DEATHS)).thenReturn(deaths);
        return player;
    }

    private static OfflinePlayer[] roster(int size) {
        List<OfflinePlayer> players = new ArrayList<>();
        for (int i = 1; i <= size; i++) {
            players.add(offline(i, "Player%02d".formatted(i), 20 * i, i));
        }
        return players.toArray(new OfflinePlayer[0]);
    }

    private PlayerSummary summary(String name) {
        return feature.snapshots().current().summaries().stream().filter(s -> s.name().equals(name)).findFirst()
                .orElseThrow();
    }

    @Test
    void aPlayerWhoNeverJoinedSincePluginInstallAppearsWithCorrectValuesAfterTheStartupSweep() throws Exception {
        doReturn(new OfflinePlayer[] {offline(1, "Veteran", 72_000, 3)}).when(server).getOfflinePlayers();
        start(60, 5, 24);

        tick(1);
        settle();

        PlayerSummary veteran = summary("Veteran");
        assertThat(veteran.online()).isFalse();
        assertThat(veteran.lastSeenAt()).isEqualTo(Instant.ofEpochMilli(5_000L).toString());
        assertThat(veteran.playtimeSeconds()).isEqualTo(3600L);
        assertThat(veteran.deaths()).isEqualTo(3);
    }

    @Test
    void playersWhoNeverPlayedAreSkipped() throws Exception {
        OfflinePlayer stranger = offline(2, "Stranger", 0, 0);
        when(stranger.hasPlayedBefore()).thenReturn(false);
        doReturn(new OfflinePlayer[] {offline(1, "Veteran", 20, 0), stranger}).when(server).getOfflinePlayers();
        start(60, 5, 24);

        tick(1);
        settle();

        assertThat(feature.snapshots().current().summaries()).extracting(PlayerSummary::name)
                .containsExactly("Veteran");
    }

    @Test
    void noMoreThanBatchSizePlayersAreReadPerTick() throws Exception {
        OfflinePlayer[] players = roster(12);
        doReturn(players).when(server).getOfflinePlayers();
        start(60, 5, 24);

        int[] expectedReadsPerTick = {5, 5, 2, 0};
        int readSoFar = 0;
        for (int expected : expectedReadsPerTick) {
            tick(1);
            int total = reads(players);
            assertThat(total - readSoFar).isEqualTo(expected);
            readSoFar = total;
        }
    }

    private static int reads(OfflinePlayer... players) {
        int total = 0;
        for (OfflinePlayer player : players) {
            total += (int) mockingDetails(player).getInvocations().stream()
                    .filter(i -> i.getMethod().getName().equals("getStatistic")
                            && i.getArguments()[0] == Statistic.PLAY_ONE_MINUTE)
                    .count();
        }
        return total;
    }

    @Test
    void theEndpointAnswers503DuringTheFirstSweepAnd200AfterIt() throws Exception {
        doReturn(roster(12)).when(server).getOfflinePlayers();
        start(60, 5, 24);
        Javalin app = Javalin.create(
                cfg -> cfg.jsonMapper(new JavalinJackson(new com.fasterxml.jackson.databind.ObjectMapper(), true)));
        StatsRoutes.register(app, feature.snapshots());

        JavalinTest.test(app, (server, client) -> {
            assertThat(client.get("/records/players").code()).isEqualTo(503);
            tick(1);
            assertThat(client.get("/records/players").code()).isEqualTo(503);
            tick(1);
            assertThat(client.get("/records/players").code()).isEqualTo(503);
            tick(1);
            assertThat(client.get("/records/players").code()).isEqualTo(503);
            settle();
            var response = client.get("/records/players");
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body().string()).contains("Player12");
        });
    }

    @Test
    void anEmptyRosterIsReadyAfterTheFirstTick() throws Exception {
        start(60, 5, 24);
        assertThat(feature.snapshots().current()).isNull();

        tick(1);
        assertThat(feature.snapshots().current()).isNull();
        settle();

        assertThat(feature.snapshots().current()).isNotNull();
        assertThat(feature.snapshots().current().summaries()).isEmpty();
    }

    @Test
    void anUnreadablePlayerDoesNotStopTheSweep() throws Exception {
        OfflinePlayer broken = offline(1, "Broken", 0, 0);
        when(broken.getStatistic(Statistic.DEATHS)).thenThrow(new IllegalStateException("corrupt stats file"));
        doReturn(new OfflinePlayer[] {broken, offline(2, "Fine", 20, 1)}).when(server).getOfflinePlayers();
        start(60, 5, 24);

        tick(1);
        settle();

        assertThat(feature.snapshots().current().summaries()).extracting(PlayerSummary::name)
                .containsExactly("Fine");
    }

    @Test
    void onlinePlayersAreRefreshedAtTheConfiguredInterval() throws Exception {
        Player alice = online(1, "Alice", 1_200, 0);
        doReturn(List.of(alice)).when(server).getOnlinePlayers();
        doReturn(new OfflinePlayer[] {alice}).when(server).getOfflinePlayers();
        start(30, 5, 24);
        tick(1);
        settle();
        assertThat(summary("Alice").playtimeSeconds()).isEqualTo(60L);
        assertThat(summary("Alice").online()).isTrue();

        when(alice.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(2_400);
        pass(Duration.ofSeconds(27));
        assertThat(summary("Alice").playtimeSeconds()).isEqualTo(60L);

        pass(Duration.ofSeconds(1));
        settle();
        assertThat(summary("Alice").playtimeSeconds()).isEqualTo(120L);
        assertThat(summary("Alice").online()).isTrue();

        when(alice.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(3_600);
        pass(Duration.ofSeconds(28));
        settle();
        assertThat(summary("Alice").playtimeSeconds()).isEqualTo(180L);
    }

    @Test
    void everyKnownPlayerIsReadAgainEverySweepInterval() throws Exception {
        OfflinePlayer bob = offline(2, "Bob", 20, 1);
        doReturn(new OfflinePlayer[] {bob}).when(server).getOfflinePlayers();
        start(60, 5, 24);
        tick(1);
        settle();
        assertThat(summary("Bob").deaths()).isEqualTo(1);

        when(bob.getStatistic(Statistic.DEATHS)).thenReturn(9);
        pass(Duration.ofHours(23));
        assertThat(summary("Bob").deaths()).isEqualTo(1);

        pass(Duration.ofHours(1).plus(TICK));
        settle();
        assertThat(summary("Bob").deaths()).isEqualTo(9);
    }

    @Test
    void laterSweepsAlsoReadInBatches() throws Exception {
        OfflinePlayer[] players = roster(12);
        doReturn(players).when(server).getOfflinePlayers();
        start(60, 5, 1);
        tick(3);
        for (OfflinePlayer player : players) {
            clearInvocations(player);
        }

        pass(Duration.ofHours(1).minus(TICK.multipliedBy(3)));

        assertThat(reads(players)).isZero();
        pass(TICK);
        assertThat(reads(players)).isEqualTo(5);
    }

    @Test
    void stoppingTheFeatureCancelsEverySweepTask() throws Exception {
        OfflinePlayer[] players = roster(12);
        doReturn(players).when(server).getOfflinePlayers();
        start(1, 5, 1);
        tick(1);

        feature.stop();
        for (OfflinePlayer player : players) {
            clearInvocations(player);
        }
        scheduler.advance(Duration.ofHours(3));

        assertThat(reads(players)).isZero();
    }

    @Test
    void onlineRefreshSpreadsLargeRostersAcrossTicks() throws Exception {
        List<Player> players = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            players.add(online(i, "Online%02d".formatted(i), 20 * i, 0));
        }
        doReturn(players).when(server).getOnlinePlayers();
        doReturn(new OfflinePlayer[0]).when(server).getOfflinePlayers();
        start(30, 3, 24);
        tick(1);
        settle();
        for (Player player : players) {
            clearInvocations(player);
        }

        // Trigger the 30s online refresh: first batch of 3 runs immediately.
        pass(Duration.ofSeconds(30).minus(TICK).minus(StatsService.DEFAULT_REBUILD_DELAY));
        assertThat(reads(players.toArray(OfflinePlayer[]::new))).isEqualTo(3);

        // Next tick reads 3 more (6 total).
        tick(1);
        assertThat(reads(players.toArray(OfflinePlayer[]::new))).isEqualTo(6);

        // Final tick reads the 7th player and cancels the task.
        tick(1);
        assertThat(reads(players.toArray(OfflinePlayer[]::new))).isEqualTo(7);

        tick(1);
        assertThat(reads(players.toArray(OfflinePlayer[]::new))).isEqualTo(7);
    }

    @Test
    void slowReadsStopAtThePerTickTimeBudget() throws Exception {
        MutableClock clock = new MutableClock(NOW);
        OfflinePlayer[] players = roster(4);
        for (OfflinePlayer player : players) {
            when(player.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenAnswer(inv -> {
                clock.advance(Duration.ofMillis(3));
                return 20;
            });
        }
        doReturn(players).when(server).getOfflinePlayers();
        feature = StatsFeature.start(new StatsConfig(true, 60, 5, 24, null, null), dir,
                server, scheduler, mock(EventBus.class), Logger.getLogger("test"), clock);

        // Even with batchSize=5, each 3ms read exhausts the 2ms budget after 1 player.
        tick(1);
        assertThat(reads(players)).isEqualTo(1);
        tick(1);
        assertThat(reads(players)).isEqualTo(2);
        tick(2);
        assertThat(reads(players)).isEqualTo(4);
    }

    @Test
    void offlinePlayersAreReadFromJsonOffThreadWithoutCallingGetStatistic() throws Exception {
        Path worldDir = Files.createDirectories(dir.resolve("world"));
        Path statsDir = Files.createDirectories(worldDir.resolve("players/stats"));
        World world = mock(World.class);
        when(world.getWorldFolder()).thenReturn(worldDir.toFile());
        when(world.getName()).thenReturn("world");
        when(server.getWorlds()).thenReturn(List.of(world));
        when(server.getWorldContainer()).thenReturn(dir.toFile());

        OfflinePlayer veteran = offline(1, "Veteran", 0, 0);
        Files.writeString(statsDir.resolve(veteran.getUniqueId() + ".json"), """
                {"stats":{"minecraft:custom":{"minecraft:play_time":72000,"minecraft:deaths":4},
                "minecraft:mined":{"minecraft:stone":15}},"DataVersion":4325}""");
        Player alice = online(2, "Alice", 1_200, 1);
        doReturn(List.of(alice)).when(server).getOnlinePlayers();
        doReturn(new OfflinePlayer[] {veteran, alice}).when(server).getOfflinePlayers();

        DeferredAsyncScheduler asyncScheduler = new DeferredAsyncScheduler();
        feature = StatsFeature.start(new StatsConfig(true, 60, 5, 24, null, null), dir,
                server, asyncScheduler, mock(EventBus.class), Logger.getLogger("test"),
                Clock.fixed(NOW, ZoneOffset.UTC));

        // First tick reads Alice (online) synchronously and queues Veteran's JSON read async.
        asyncScheduler.advance(TICK);
        feature.awaitIdle();
        assertThat(reads(veteran)).isZero();
        assertThat(reads(alice)).isEqualTo(1);
        // Sweep must not finish until the queued async offline batch completes.
        assertThat(asyncScheduler.pendingAsync()).isEqualTo(1);
        asyncScheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
        feature.awaitIdle();
        assertThat(feature.snapshots().current()).isNull();

        // Completing the async batch publishes Veteran's JSON stats and finishes the sweep.
        asyncScheduler.runAllAsync();
        feature.awaitIdle();
        asyncScheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
        feature.awaitIdle();

        assertThat(reads(veteran)).isZero();
        PlayerSummary vet = summary("Veteran");
        assertThat(vet.online()).isFalse();
        assertThat(vet.playtimeSeconds()).isEqualTo(3600L);
        assertThat(vet.deaths()).isEqualTo(4);
        assertThat(summary("Alice").playtimeSeconds()).isEqualTo(60L);
    }

    @Test
    void corruptOfflineJsonSkipsOnlyThatPlayer() throws Exception {
        Path worldDir = Files.createDirectories(dir.resolve("world"));
        Path statsDir = Files.createDirectories(worldDir.resolve("players/stats"));
        World world = mock(World.class);
        when(world.getWorldFolder()).thenReturn(worldDir.toFile());
        when(world.getName()).thenReturn("world");
        when(server.getWorlds()).thenReturn(List.of(world));
        when(server.getWorldContainer()).thenReturn(dir.toFile());

        OfflinePlayer broken = offline(1, "Broken", 0, 0);
        OfflinePlayer fine = offline(2, "Fine", 0, 0);
        Files.writeString(statsDir.resolve(broken.getUniqueId() + ".json"), "{corrupt");
        Files.writeString(statsDir.resolve(fine.getUniqueId() + ".json"),
                "{\"stats\":{\"minecraft:custom\":{\"minecraft:deaths\":2}},\"DataVersion\":4325}");
        doReturn(new OfflinePlayer[] {broken, fine}).when(server).getOfflinePlayers();

        start(60, 5, 24);
        tick(1);
        settle();

        assertThat(feature.snapshots().current().summaries()).extracting(PlayerSummary::name)
                .containsExactly("Fine");
        assertThat(summary("Fine").deaths()).isEqualTo(2);
    }

    @Test
    void stoppingDuringInFlightAsyncSweepDiscardsStaleResults() throws Exception {
        Path worldDir = Files.createDirectories(dir.resolve("world"));
        Path statsDir = Files.createDirectories(worldDir.resolve("players/stats"));
        World world = mock(World.class);
        when(world.getWorldFolder()).thenReturn(worldDir.toFile());
        when(world.getName()).thenReturn("world");
        when(server.getWorlds()).thenReturn(List.of(world));
        when(server.getWorldContainer()).thenReturn(dir.toFile());

        OfflinePlayer veteran = offline(1, "Veteran", 0, 0);
        Files.writeString(statsDir.resolve(veteran.getUniqueId() + ".json"),
                "{\"stats\":{\"minecraft:custom\":{\"minecraft:deaths\":2}},\"DataVersion\":4325}");
        doReturn(new OfflinePlayer[] {veteran}).when(server).getOfflinePlayers();

        DeferredAsyncScheduler asyncScheduler = new DeferredAsyncScheduler();
        feature = StatsFeature.start(new StatsConfig(true, 60, 5, 24, null, null), dir,
                server, asyncScheduler, mock(EventBus.class), Logger.getLogger("test"),
                Clock.fixed(NOW, ZoneOffset.UTC));

        asyncScheduler.advance(TICK);
        assertThat(asyncScheduler.pendingAsync()).isEqualTo(1);

        feature.stop();
        // Running the abandoned async task after stop must not throw or publish a snapshot.
        asyncScheduler.runAllAsync();
        assertThat(feature.snapshots().current()).isNull();
    }

    @Test
    void playerWhoJoinsDuringInFlightAsyncSweepIsNotOverwrittenWithStaleOfflineStats() throws Exception {
        Path worldDir = Files.createDirectories(dir.resolve("world"));
        Path statsDir = Files.createDirectories(worldDir.resolve("players/stats"));
        World world = mock(World.class);
        when(world.getWorldFolder()).thenReturn(worldDir.toFile());
        when(world.getName()).thenReturn("world");
        when(server.getWorlds()).thenReturn(List.of(world));
        when(server.getWorldContainer()).thenReturn(dir.toFile());

        OfflinePlayer veteran = offline(1, "Veteran", 0, 0);
        Files.writeString(statsDir.resolve(veteran.getUniqueId() + ".json"),
                "{\"stats\":{\"minecraft:custom\":{\"minecraft:deaths\":99}},\"DataVersion\":4325}");
        doReturn(new OfflinePlayer[] {veteran}).when(server).getOfflinePlayers();

        DeferredAsyncScheduler asyncScheduler = new DeferredAsyncScheduler();
        feature = StatsFeature.start(new StatsConfig(true, 60, 5, 24, null, null), dir,
                server, asyncScheduler, mock(EventBus.class), Logger.getLogger("test"),
                Clock.fixed(NOW, ZoneOffset.UTC));

        asyncScheduler.advance(TICK);
        assertThat(asyncScheduler.pendingAsync()).isEqualTo(1);

        // Veteran logs in before the async offline read finishes.
        Player joined = online(1, "Veteran", 20, 1);
        when(server.getPlayer(veteran.getUniqueId())).thenReturn(joined);
        feature.collector().playerOnline(joined);

        asyncScheduler.runAllAsync();
        feature.awaitIdle();
        asyncScheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
        feature.awaitIdle();

        assertThat(summary("Veteran").online()).isTrue();
        assertThat(summary("Veteran").deaths()).isZero();
    }

    /** MockScheduler variant that queues {@link #runAsync} tasks so tests control async completion order. */
    private static final class DeferredAsyncScheduler implements Scheduler {
        private final MockScheduler delegate = new MockScheduler();
        private final Queue<Runnable> asyncQueue = new ArrayDeque<>();

        @Override
        public Task runOnMain(Runnable task) {
            return delegate.runOnMain(task);
        }

        @Override
        public Task runAsync(Runnable task) {
            asyncQueue.add(task);
            return new Task() {
                private boolean cancelled;

                @Override
                public void cancel() {
                    cancelled = true;
                }

                @Override
                public boolean isCancelled() {
                    return cancelled;
                }
            };
        }

        @Override
        public Task runLater(Duration delay, Runnable task) {
            return delegate.runLater(delay, task);
        }

        @Override
        public Task runRepeating(Duration delay, Duration period, Runnable task) {
            return delegate.runRepeating(delay, period, task);
        }

        @Override
        public boolean isMainThread() {
            return true;
        }

        void advance(Duration duration) {
            delegate.advance(duration);
        }

        int pendingAsync() {
            return asyncQueue.size();
        }

        void runAllAsync() {
            while (!asyncQueue.isEmpty()) {
                asyncQueue.poll().run();
            }
        }
    }
}
