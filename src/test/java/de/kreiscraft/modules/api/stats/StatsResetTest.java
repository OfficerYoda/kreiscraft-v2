package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.testsupport.MockScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsResetTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
    private static final Duration TICK = Duration.ofMillis(50);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final java.util.function.Consumer<Player> WIPER = p -> p.setStatistic(Statistic.DEATHS, 0);
    private static final UUID ONLINE_ID = new UUID(0, 1);
    private static final UUID OFFLINE_ID = new UUID(0, 2);
    private static final UUID OTHER_ID = new UUID(0, 3);

    @TempDir
    Path dir;

    private Path statsDir;
    private Path advancementsDir;
    private Server server;
    private MockScheduler scheduler;
    private StatsStore store;
    private StatsSnapshotHolder holder;
    private StatsService service;
    private StatsCollector collector;
    private StatsRefresher refresher;
    private StatsReset reset;
    private final AtomicInteger onlineDeaths = new AtomicInteger(5);
    private final List<OfflinePlayer> roster = new ArrayList<>();
    private final List<Player> online = new ArrayList<>();
    private final List<StatsReset.Report> reports = new ArrayList<>();
    private int batchSize = 5;

    @BeforeEach
    void setUp() throws Exception {
        statsDir = dir.resolve("world/players/stats");
        Files.createDirectories(statsDir);
        advancementsDir = dir.resolve("world/players/advancements");
        Files.createDirectories(advancementsDir);
        Files.writeString(advancementsDir.resolve(OFFLINE_ID + ".json"), "{}");
        Files.writeString(advancementsDir.resolve(ONLINE_ID + ".json"), "{}");
        writeStats(OFFLINE_ID, 7);
        writeStats(OTHER_ID, 2);

        server = mock(Server.class);
        scheduler = new MockScheduler();
        online.add(onlinePlayer(ONLINE_ID, "Online"));
        roster.add(online.get(0));
        roster.add(offlinePlayer(OFFLINE_ID, "Offline"));
        roster.add(offlinePlayer(OTHER_ID, "Other"));
        doReturn(online).when(server).getOnlinePlayers();
        when(server.getOfflinePlayers()).thenAnswer(inv -> roster.toArray(new OfflinePlayer[0]));
        for (OfflinePlayer player : roster) {
            when(server.getOfflinePlayer(player.getUniqueId())).thenReturn(player);
        }

        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        holder = new StatsSnapshotHolder();
        service = new StatsService(store, holder, Set.of(), Runnable::run, CLOCK, Logger.getLogger("test"), scheduler,
                StatsService.DEFAULT_REBUILD_DELAY);
        service.initialize(Set.of(ONLINE_ID));
        StatsConfig config = new StatsConfig(true, 100_000, batchSize, 24, null, null);
        collector = new StatsCollector(service, CLOCK, config, server);
        refresher = new StatsRefresher(scheduler, server, collector, service, config, Logger.getLogger("test"), CLOCK);
        refresher.start();
        tick(1);
        settle();
        newReset();
    }

    @AfterEach
    void tearDown() {
        refresher.stop();
        store.close();
    }

    private void newReset() {
        reset = new StatsReset(server, scheduler, service, refresher, collector, WIPER, () -> statsDir,
                () -> advancementsDir, () -> 9999, dir, CLOCK, batchSize, Logger.getLogger("test"));
    }

    private void tick(int ticks) {
        for (int i = 0; i < ticks; i++) {
            scheduler.advance(TICK);
        }
    }

    private void writeStats(UUID uuid, int deaths) throws Exception {
        Files.writeString(statsDir.resolve(uuid + ".json"),
                "{\"stats\":{\"minecraft:custom\":{\"minecraft:deaths\":" + deaths + "}},\"DataVersion\":4325}");
    }

    private int deathsInFile(UUID uuid) {
        try {
            return JSON.readTree(statsDir.resolve(uuid + ".json").toFile()).path("stats").path("minecraft:custom")
                    .path("minecraft:deaths").asInt(0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private OfflinePlayer offlinePlayer(UUID uuid, String name) {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getName()).thenReturn(name);
        when(player.hasPlayedBefore()).thenReturn(true);
        when(player.getFirstPlayed()).thenReturn(1_000L);
        when(player.getLastSeen()).thenReturn(5_000L);
        when(player.getStatistic(Statistic.DEATHS)).thenAnswer(inv -> deathsInFile(uuid));
        return player;
    }

    private Player onlinePlayer(UUID uuid, String name) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getName()).thenReturn(name);
        when(player.hasPlayedBefore()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(player.getFirstPlayed()).thenReturn(1_000L);
        when(player.getStatistic(Statistic.DEATHS)).thenAnswer(inv -> onlineDeaths.get());
        doAnswer(inv -> {
            onlineDeaths.set(inv.getArgument(1));
            return null;
        }).when(player).setStatistic(eq(Statistic.DEATHS), anyInt());
        return player;
    }

    private int deaths(String name) {
        return holder.current().summaries().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow()
                .deaths();
    }

    /** Runs ticks until the reset (including the fresh sweep) is over. */
    private void finishReset() {
        for (int i = 0; i < 200 && reset.isRunning(); i++) {
            tick(1);
        }
        assertThat(reset.isRunning()).isFalse();
        settle();
    }

    private void settle() {
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
    }

    @Test
    void theStartupSweepFilledTheSnapshotBeforeAnyReset() {
        assertThat(deaths("Online")).isEqualTo(5);
        assertThat(deaths("Offline")).isEqualTo(7);
    }

    @Test
    void everyPlayersValuesAreZeroAfterTheResetAndStayZeroAfterTheNextSweep() {
        assertThat(reset.start(reports::add)).isTrue();
        finishReset();

        assertThat(deaths("Online")).isZero();
        assertThat(deaths("Offline")).isZero();
        assertThat(deaths("Other")).isZero();
        assertThat(onlineDeaths.get()).isZero();
        assertThat(deathsInFile(OFFLINE_ID)).isZero();

        scheduler.advance(Duration.ofHours(25));
        scheduler.advance(Duration.ofSeconds(10));
        assertThat(deaths("Online")).isZero();
        assertThat(deaths("Offline")).isZero();
        assertThat(deaths("Other")).isZero();
    }

    @Test
    void theOfflineFilesKeepTheirDataVersion() throws Exception {
        reset.start(reports::add);
        finishReset();

        assertThat(JSON.readTree(statsDir.resolve(OFFLINE_ID + ".json").toFile()).get("DataVersion").asInt())
                .isEqualTo(4325);
    }

    @Test
    void cachedStatsBredCountsAndTheActivityFeedAreClearedButPlayersSurvive() throws Exception {
        service.animalBred(ONLINE_ID, "minecraft:cow");
        service.eventOccurred(new NewActivityEvent("death", 4_000L, ONLINE_ID, null, "fell",
                new EventData("fall", null, null, null)));

        reset.start(reports::add);
        finishReset();

        assertThat(service.events().page(new EventQuery(10, null, null, null)).events()).isEmpty();
        List<StoredPlayer> players = store.loadPlayers();
        assertThat(players).hasSize(3);
        for (StoredPlayer player : players) {
            assertThat(player.tallies().getOrDefault(Tallies.BRED, List.of())).isEmpty();
            assertThat(player.stat(StatKeys.DEATHS)).isZero();
        }
    }

    @Test
    void offlineAdvancementFilesAreDeletedAndOnlineOnesLeftToTheWiper() {
        reset.start(reports::add);
        finishReset();

        assertThat(advancementsDir.resolve(OFFLINE_ID + ".json")).doesNotExist();
        assertThat(advancementsDir.resolve(ONLINE_ID + ".json")).exists();
    }

    @Test
    void aTimestampedBackupWithTheOldDataIsWrittenFirst() throws Exception {
        reset.start(reports::add);
        finishReset();

        Path backup = dir.resolve("stats-backup-20261214-100000.db");
        assertThat(backup).exists();
        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).backup()).isEqualTo(backup);
        try (StatsStore copy = StatsStore.open(backup, MigrationSet.bundled())) {
            assertThat(copy.loadPlayers()).anySatisfy(p -> {
                assertThat(p.name()).isEqualTo("Offline");
                assertThat(p.stat(StatKeys.DEATHS)).isEqualTo(7.0);
            });
        }
    }

    @Test
    void twoResetsInTheSameSecondKeepBothBackups() {
        reset.start(reports::add);
        finishReset();
        reset.start(reports::add);
        finishReset();

        assertThat(reports).hasSize(2).allSatisfy(report -> assertThat(report.error()).isNull());
        assertThat(reports.get(1).backup()).isNotEqualTo(reports.get(0).backup()).exists();
        assertThat(reports.get(0).backup()).exists();
    }

    @Test
    void theEndpointsAnswer503AndJoinsAreBlockedUntilTheResetIsDone() {
        reset.start(reports::add);

        assertThat(holder.current()).isNull();
        assertThat(reset.isRunning()).isTrue();
        assertThat(reset.joinsBlocked()).isTrue();

        finishReset();

        assertThat(reset.joinsBlocked()).isFalse();
        assertThat(holder.current()).isNotNull();
    }

    @Test
    void joinsAreAllowedAgainOnceTheDataIsWipedWhileTheFreshSweepStillRuns() {
        for (int i = 0; i < 20; i++) {
            roster.add(offlinePlayer(new UUID(0, 100 + i), "Extra" + i));
        }
        reset.start(reports::add);
        for (int i = 0; i < 200 && reports.isEmpty(); i++) {
            tick(1);
        }

        assertThat(reports).hasSize(1);
        assertThat(reset.joinsBlocked()).isFalse();
        assertThat(reset.isRunning()).isTrue();
        assertThat(holder.current()).isNull();
        finishReset();
        assertThat(holder.current()).isNotNull();
    }

    @Test
    void aSecondResetWhileOneIsRunningIsRefused() {
        assertThat(reset.start(reports::add)).isTrue();

        assertThat(reset.start(reports::add)).isFalse();

        finishReset();
        assertThat(reports).hasSize(1);
        assertThat(reset.start(reports::add)).isTrue();
    }

    @Test
    void onlinePlayersAreWipedAFewPerTick() {
        batchSize = 2;
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Player player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(new UUID(1, i));
            when(player.getName()).thenReturn("Bulk" + i);
            when(player.isOnline()).thenReturn(true);
            players.add(player);
        }
        online.clear();
        online.addAll(players);
        newReset();

        reset.start(reports::add);
        tick(1);
        long wiped = players.stream().filter(p -> mockingDetailsHasReads(p)).count();

        assertThat(wiped).isEqualTo(2);
        tick(1);
        assertThat(players.stream().filter(p -> mockingDetailsHasReads(p)).count()).isEqualTo(4);
        finishReset();
        assertThat(players.stream().filter(p -> mockingDetailsHasReads(p)).count()).isEqualTo(5);
    }

    private static boolean mockingDetailsHasReads(Player player) {
        return !org.mockito.Mockito.mockingDetails(player).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("setStatistic")).toList().isEmpty();
    }

    @Test
    void theReportCountsResetPlayersAndNamesTheFailures() throws Exception {
        Files.delete(statsDir.resolve(OTHER_ID + ".json"));
        Files.createDirectory(statsDir.resolve(OTHER_ID + ".json"));
        Files.writeString(statsDir.resolve(OTHER_ID + ".json").resolve("inside"), "x");

        reset.start(reports::add);
        finishReset();

        StatsReset.Report report = reports.get(0);
        assertThat(report.error()).isNull();
        assertThat(report.reset()).isEqualTo(2);
        assertThat(report.failed()).containsExactly("Other");
    }

    @Test
    void aFailingBackupAbortsTheResetWithoutWipingAnything() {
        reset = new StatsReset(server, scheduler, service, refresher, collector, WIPER, () -> statsDir,
                () -> advancementsDir, () -> 9999, dir.resolve("missing"), CLOCK, batchSize, Logger.getLogger("test"));

        reset.start(reports::add);
        finishReset();

        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).error()).isNotNull();
        assertThat(reports.get(0).reset()).isZero();
        assertThat(onlineDeaths.get()).isEqualTo(5);
        assertThat(deathsInFile(OFFLINE_ID)).isEqualTo(7);
        assertThat(holder.current()).isNotNull();
        assertThat(deaths("Offline")).isEqualTo(7);
    }

    @Test
    void breedingWhileTheResetRunsIsNotCounted() throws Exception {
        reset.start(reports::add);
        org.bukkit.event.entity.EntityBreedEvent breed = mock(org.bukkit.event.entity.EntityBreedEvent.class);
        when(breed.getBreeder()).thenReturn(online.get(0));
        when(breed.getEntityType()).thenReturn(org.bukkit.entity.EntityType.COW);
        collector.onBreed(breed);
        finishReset();

        for (StoredPlayer player : store.loadPlayers()) {
            assertThat(player.tallies().getOrDefault(Tallies.BRED, List.of())).isEmpty();
        }
    }
}
