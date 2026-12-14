package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsStorePlayersTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @TempDir
    Path dir;

    private StatsStore store;

    @BeforeEach
    void open() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
    }

    @AfterEach
    void close() {
        store.close();
    }

    @Test
    void joinStoresPlayerAsOnline() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);

        StoredPlayer alice = only(store.loadPlayers());
        assertThat(alice.uuid()).isEqualTo(ALICE);
        assertThat(alice.name()).isEqualTo("Alice");
        assertThat(alice.firstJoinedAt()).isEqualTo(1_000L);
        assertThat(alice.lastSeenAt()).isNull();
        assertThat(alice.hidden()).isFalse();
    }

    @Test
    void rejoinUpdatesNameAndGoesOnlineAgainButKeepsFirstJoin() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);
        store.recordQuit(ALICE, "Alice", 1_000L, StatsReading.of(Map.of("deaths", 1.0)), 5_000L);

        store.recordJoin(ALICE, "AliceRenamed", 9_000L);

        StoredPlayer alice = only(store.loadPlayers());
        assertThat(alice.name()).isEqualTo("AliceRenamed");
        assertThat(alice.firstJoinedAt()).isEqualTo(1_000L);
        assertThat(alice.lastSeenAt()).isNull();
        assertThat(alice.stats()).containsEntry("deaths", 1.0);
    }

    @Test
    void quitStoresStatsAndLastSeen() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);

        store.recordQuit(ALICE, "Alice", 1_000L,
                StatsReading.of(Map.of(StatKeys.PLAYTIME_SECONDS, 3600.0, StatKeys.DEATHS, 3.0)), 7_000L);

        StoredPlayer alice = only(store.loadPlayers());
        assertThat(alice.lastSeenAt()).isEqualTo(7_000L);
        assertThat(alice.stats()).containsEntry(StatKeys.PLAYTIME_SECONDS, 3600.0).containsEntry(StatKeys.DEATHS, 3.0);
    }

    @Test
    void quitWithoutPriorJoinStillCreatesThePlayer() throws Exception {
        store.recordQuit(BOB, "Bob", 2_000L, StatsReading.of(Map.of("deaths", 2.0)), 3_000L);

        StoredPlayer bob = only(store.loadPlayers());
        assertThat(bob.name()).isEqualTo("Bob");
        assertThat(bob.firstJoinedAt()).isEqualTo(2_000L);
        assertThat(bob.lastSeenAt()).isEqualTo(3_000L);
    }

    @Test
    void replacingStatsKeepsDistanceAndTalliesOfOtherListsIntact() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);
        StatsReading first = new StatsReading(Map.of("deaths", 1.0), Map.of("walk", 10.5),
                Map.of("mined", List.of(new Tally("minecraft:stone", "Stone", 4))));
        store.replaceStats(ALICE, first);
        store.replaceStats(ALICE, new StatsReading(Map.of("deaths", 2.0), Map.of("walk", 20.0), Map.of()));

        StoredPlayer alice = only(store.loadPlayers());
        assertThat(alice.stats()).isEqualTo(Map.of("deaths", 2.0));
        assertThat(alice.distanceByMode()).isEqualTo(Map.of("walk", 20.0));
        assertThat(alice.tallies()).isEqualTo(Map.of("mined", List.of(new Tally("minecraft:stone", "Stone", 4))));
    }

    @Test
    void replacingATallyListReplacesOnlyThatList() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);
        store.replaceStats(ALICE, new StatsReading(Map.of(), Map.of(), Map.of(
                "mined", List.of(new Tally("minecraft:stone", "Stone", 4)),
                "bred", List.of(new Tally("minecraft:cow", "Cow", 2)))));

        store.replaceStats(ALICE, new StatsReading(Map.of(), Map.of(),
                Map.of("mined", List.of(new Tally("minecraft:dirt", "Dirt", 9)))));

        StoredPlayer alice = only(store.loadPlayers());
        assertThat(alice.tallies().get("mined")).containsExactly(new Tally("minecraft:dirt", "Dirt", 9));
        assertThat(alice.tallies().get("bred")).containsExactly(new Tally("minecraft:cow", "Cow", 2));
    }

    @Test
    void sweepCreatesAnUnknownPlayerAsOfflineWithItsStats() throws Exception {
        store.recordRefreshes(List.of(new PlayerRefresh(BOB, "Bob", 2_000L, 6_000L,
                StatsReading.of(Map.of(StatKeys.DEATHS, 4.0)))));

        StoredPlayer bob = only(store.loadPlayers());
        assertThat(bob.name()).isEqualTo("Bob");
        assertThat(bob.firstJoinedAt()).isEqualTo(2_000L);
        assertThat(bob.lastSeenAt()).isEqualTo(6_000L);
        assertThat(bob.stats()).isEqualTo(Map.of(StatKeys.DEATHS, 4.0));
    }

    @Test
    void sweepKeepsTheSessionStateOfAKnownPlayer() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);
        store.recordJoin(BOB, "Bob", 1_000L);
        store.recordQuit(BOB, "Bob", 1_000L, StatsReading.of(Map.of()), 3_000L);

        store.recordRefreshes(List.of(
                new PlayerRefresh(ALICE, "Alice", 1_000L, 9_000L, StatsReading.of(Map.of(StatKeys.DEATHS, 1.0))),
                new PlayerRefresh(BOB, "Bob", 1_000L, 9_000L, StatsReading.of(Map.of(StatKeys.DEATHS, 2.0)))));

        Map<UUID, StoredPlayer> byId = new java.util.HashMap<>();
        store.loadPlayers().forEach(p -> byId.put(p.uuid(), p));
        assertThat(byId.get(ALICE).lastSeenAt()).isNull();
        assertThat(byId.get(ALICE).stats()).containsEntry(StatKeys.DEATHS, 1.0);
        assertThat(byId.get(BOB).lastSeenAt()).isEqualTo(3_000L);
        assertThat(byId.get(BOB).stats()).containsEntry(StatKeys.DEATHS, 2.0);
    }

    @Test
    void staleOnlineRowsAreClosedExceptForPlayersActuallyOnline() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);
        store.recordJoin(BOB, "Bob", 1_000L);

        store.closeStaleSessions(Set.of(BOB), 8_000L);

        Map<UUID, StoredPlayer> byId = new java.util.HashMap<>();
        store.loadPlayers().forEach(p -> byId.put(p.uuid(), p));
        assertThat(byId.get(ALICE).lastSeenAt()).isEqualTo(8_000L);
        assertThat(byId.get(BOB).lastSeenAt()).isNull();
    }

    @Test
    void dataSurvivesReopeningTheFile() throws Exception {
        store.recordJoin(ALICE, "Alice", 1_000L);
        store.close();

        try (StatsStore reopened = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled())) {
            assertThat(reopened.loadPlayers()).extracting(StoredPlayer::name).containsExactly("Alice");
        }
    }

    private static StoredPlayer only(List<StoredPlayer> players) {
        assertThat(players).hasSize(1);
        return players.getFirst();
    }
}
