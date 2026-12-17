package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsStoreResetTest {

    private static final UUID ALICE = new UUID(0, 1);

    @TempDir
    Path dir;

    private StatsStore store;

    @BeforeEach
    void open() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        store.recordJoin(ALICE, "Alice", 1_000L);
        store.recordQuit(ALICE, "Alice", 1_000L,
                new StatsReading(Map.of(StatKeys.DEATHS, 3.0), Map.of("walk", 12.0),
                        Map.of(Tallies.MINED, List.of(new Tally("minecraft:stone", "Stone", 40)), Tallies.BRED,
                                List.of(new Tally("minecraft:cow", "Cow", 2)))),
                5_000L);
        new EventLog(store, Set.of()).append(new NewActivityEvent("death", 4_000L, ALICE, null, "fell",
                new EventData("fall", null, null, null)));
    }

    @AfterEach
    void close() {
        store.close();
    }

    @Test
    void clearingStatsEmptiesStatDistanceAndEveryTallyListIncludingBred() throws Exception {
        store.clearAll();

        StoredPlayer alice = store.loadPlayers().get(0);
        assertThat(alice.stats()).isEmpty();
        assertThat(alice.distanceByMode()).isEmpty();
        assertThat(alice.tallies()).isEmpty();
    }

    @Test
    void clearingKeepsPlayersButEmptiesTheActivityFeed() throws Exception {
        store.clearAll();

        StoredPlayer alice = store.loadPlayers().get(0);
        assertThat(alice.name()).isEqualTo("Alice");
        assertThat(alice.firstJoinedAt()).isEqualTo(1_000L);
        assertThat(alice.lastSeenAt()).isEqualTo(5_000L);
        assertThat(new EventLog(store, Set.of()).page(new EventQuery(10, null, null, null)).events()).isEmpty();
    }

    @Test
    void aBackupIsAFullCopyThatOpensAsADatabase() throws Exception {
        Path backup = dir.resolve("backup.db");

        store.backupTo(backup);
        store.clearAll();

        assertThat(backup).exists();
        try (StatsStore copy = StatsStore.open(backup, MigrationSet.bundled())) {
            StoredPlayer alice = copy.loadPlayers().get(0);
            assertThat(alice.stats()).containsEntry(StatKeys.DEATHS, 3.0);
            assertThat(alice.tallies()).containsKey(Tallies.BRED);
            assertThat(new EventLog(copy, Set.of()).page(new EventQuery(10, null, null, null)).events()).hasSize(1);
        }
        assertThat(Files.list(dir).map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".bak")).toList())
                .isEmpty();
    }
}
