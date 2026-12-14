package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.testsupport.MockScheduler;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsServiceTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    @TempDir
    Path dir;

    private final MockScheduler scheduler = new MockScheduler();
    private StatsStore store;
    private StatsSnapshotHolder holder;

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        holder = new StatsSnapshotHolder();
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private StatsService service(Set<UUID> excluded) {
        return new StatsService(store, holder, excluded, Runnable::run, Clock.fixed(NOW, ZoneOffset.UTC),
                Logger.getLogger("test"), scheduler, StatsService.DEFAULT_REBUILD_DELAY);
    }

    private void flush() {
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
    }

    @Test
    void notReadyUntilInitialized() {
        service(Set.of());

        assertThat(holder.current()).isNull();
    }

    @Test
    void initializeAloneDoesNotMakeTheStatsReady() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.playerJoined(ALICE, "Alice", 1_000L);

        assertThat(holder.current()).isNull();
    }

    @Test
    void refreshesBeforeTheSweepFinishesAreStoredButNotPublished() throws Exception {
        StatsService service = service(Set.of());
        service.initialize(Set.of());

        service.playersRefreshed(List.of(new PlayerRefresh(BOB, "Bob", 1_000L, 2_000L,
                StatsReading.of(Map.of(StatKeys.DEATHS, 5.0)))));

        assertThat(holder.current()).isNull();
        assertThat(store.loadPlayers()).extracting(StoredPlayer::name).containsExactly("Bob");
    }

    @Test
    void finishingTheSweepPublishesEverythingRefreshedSoFar() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.playersRefreshed(List.of(new PlayerRefresh(BOB, "Bob", 1_000L, 2_000L,
                StatsReading.of(Map.of(StatKeys.DEATHS, 5.0)))));

        service.sweepFinished();

        flush();
        assertThat(holder.current().summaries()).extracting(PlayerSummary::name).containsExactly("Bob");
        assertThat(holder.current().summaries().getFirst().deaths()).isEqualTo(5);
    }

    @Test
    void afterTheFirstSweepEveryRefreshRepublishes() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.sweepFinished();

        service.playersRefreshed(List.of(new PlayerRefresh(BOB, "Bob", 1_000L, 2_000L,
                StatsReading.of(Map.of(StatKeys.DEATHS, 6.0)))));

        flush();
        assertThat(holder.current().summaries()).extracting(PlayerSummary::deaths).containsExactly(6);
    }

    @Test
    void initializePublishesAnEmptySnapshotForAFreshDatabase() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.sweepFinished();

        flush();
        assertThat(holder.current()).isNotNull();
        assertThat(holder.current().summaries()).isEmpty();
    }

    @Test
    void joinedPlayerIsOnline() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.sweepFinished();

        service.playerJoined(ALICE, "Alice", 1_000L);

        flush();
        PlayerSummary alice = holder.current().summaries().getFirst();
        assertThat(alice.name()).isEqualTo("Alice");
        assertThat(alice.online()).isTrue();
        assertThat(alice.lastSeenAt()).isNull();
    }

    @Test
    void quitStoresStatsAndLastSeenFromTheClock() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.sweepFinished();
        service.playerJoined(ALICE, "Alice", 1_000L);

        service.playerQuit(ALICE, "Alice", 1_000L,
                StatsReading.of(Map.of(StatKeys.PLAYTIME_SECONDS, 90.0, StatKeys.DEATHS, 2.0)));

        flush();
        PlayerSummary alice = holder.current().summaries().getFirst();
        assertThat(alice.online()).isFalse();
        assertThat(alice.lastSeenAt()).isEqualTo(NOW.toString());
        assertThat(alice.playtimeSeconds()).isEqualTo(90L);
        assertThat(alice.deaths()).isEqualTo(2);
    }

    @Test
    void excludedPlayersAreLeftOutOfTheSnapshotButStillStored() throws Exception {
        StatsService service = service(Set.of(BOB));
        service.initialize(Set.of());
        service.sweepFinished();

        service.playerJoined(ALICE, "Alice", 1_000L);
        service.playerJoined(BOB, "Bob", 1_000L);

        flush();
        assertThat(holder.current().summaries()).extracting(PlayerSummary::name).containsExactly("Alice");
        assertThat(store.loadPlayers()).hasSize(2);
    }

    @Test
    void initializeClosesSessionsLeftOpenByACrash() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);
        store.recordJoin(BOB, "Bob", 1_000L);

        StatsService service = service(Set.of());
        service.initialize(Set.of(BOB));
        service.sweepFinished();

        Map<String, PlayerSummary> byName = new java.util.HashMap<>();
        flush();
        holder.current().summaries().forEach(s -> byName.put(s.name(), s));
        assertThat(byName.get("Alice").online()).isFalse();
        assertThat(byName.get("Alice").lastSeenAt()).isEqualTo(NOW.toString());
        assertThat(byName.get("Bob").online()).isTrue();
    }

    @Test
    void aFailingStoreKeepsTheLastSnapshotAndDoesNotThrow() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.sweepFinished();
        service.playerJoined(ALICE, "Alice", 1_000L);
        flush();
        store.close();

        service.playerJoined(BOB, "Bob", 1_000L);

        flush();
        assertThat(holder.current().summaries()).extracting(PlayerSummary::name).containsExactly("Alice");
    }

    private java.util.List<Tally> bred(UUID uuid) {
        return PlayerStats.of(holder.current().lookup().find(uuid.toString()).orElseThrow(),
                holder.current().rankings()).favorites().get("bred");
    }

    @Test
    void breedingIncrementsTheBredFavouritePerSpecies() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.sweepFinished();
        service.playerJoined(ALICE, "Alice", 1_000L);

        service.animalBred(ALICE, "minecraft:cow");
        service.animalBred(ALICE, "minecraft:cow");
        service.animalBred(ALICE, "minecraft:pig");

        flush();
        assertThat(bred(ALICE)).containsExactly(new Tally("minecraft:cow", "Cow", 2),
                new Tally("minecraft:pig", "Pig", 1));
    }

    @Test
    void bredFavouritesSurviveARefreshOfTheVanillaStatistics() {
        StatsService service = service(Set.of());
        service.initialize(Set.of());
        service.sweepFinished();
        service.playerJoined(ALICE, "Alice", 1_000L);
        service.animalBred(ALICE, "minecraft:cow");

        service.statsRefreshed(ALICE, new StatsMapper(new MaterialCatalog(Set.of(), Set.of(), Set.of(), Set.of()),
                Set.of(), Set.of()).map(RawStats.builder().count(VanillaStat.ANIMALS_BRED, 9).build()));
        service.playerQuit(ALICE, "Alice", 1_000L, StatsReading.of(Map.of(StatKeys.DEATHS, 1.0)));

        flush();
        assertThat(bred(ALICE)).containsExactly(new Tally("minecraft:cow", "Cow", 1));
    }
}
