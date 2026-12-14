package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlayerStatsTest {

    private static StoredPlayer player(int n, String name, Long lastSeen, Map<String, Double> stats,
            Map<String, Double> distances, Map<String, List<Tally>> tallies) {
        return new StoredPlayer(new UUID(0, n), name, 1_700_000_000_000L, lastSeen, false, stats, distances, tallies);
    }

    private static PlayerStats stats(StoredPlayer subject, StoredPlayer... others) {
        List<StoredPlayer> all = new ArrayList<>(List.of(others));
        all.add(subject);
        return PlayerStats.of(subject, StatRankings.of(all));
    }

    @Test
    void carriesTheSummaryFieldsAndFirstJoin() {
        var alice = player(1, "Alice", 1_700_000_100_000L,
                Map.of(StatKeys.PLAYTIME_SECONDS, 3600.0, StatKeys.DEATHS, 4.0), Map.of(), Map.of());

        PlayerStats doc = stats(alice);

        assertThat(doc.uuid()).isEqualTo(new UUID(0, 1).toString());
        assertThat(doc.name()).isEqualTo("Alice");
        assertThat(doc.online()).isFalse();
        assertThat(doc.lastSeenAt()).isEqualTo(Instant.ofEpochMilli(1_700_000_100_000L).toString());
        assertThat(doc.playtimeSeconds()).isEqualTo(3600L);
        assertThat(doc.deaths()).isEqualTo(4);
        assertThat(doc.firstJoinedAt()).isEqualTo(Instant.ofEpochMilli(1_700_000_000_000L).toString());
    }

    @Test
    void everyStatAndRankIsPresentEvenWithNothingStored() {
        PlayerStats doc = stats(player(1, "Alice", null, Map.of(), Map.of(), Map.of()));

        assertThat(doc.stats()).containsOnlyKeys(StatKeys.ALL);
        assertThat(doc.ranks()).containsOnlyKeys(StatKeys.ALL);
        assertThat(doc.stats().values()).containsOnly(0L);
        assertThat(doc.distanceByMode()).hasSize(17).containsEntry("walk", 0L);
        assertThat(doc.favorites()).containsOnlyKeys("mined", "placed", "killed", "bred");
        assertThat(doc.favorites().values()).allMatch(List::isEmpty);
    }

    @Test
    void ranksAndPlayerCountComeFromTheRankings() {
        var alice = player(1, "Alice", 0L, Map.of(StatKeys.DEATHS, 1.0), Map.of(), Map.of());
        var bob = player(2, "Bob", 0L, Map.of(StatKeys.DEATHS, 5.0), Map.of(), Map.of());
        var carol = player(3, "Carol", 0L, Map.of(StatKeys.DEATHS, 1.0), Map.of(), Map.of());

        PlayerStats doc = stats(alice, bob, carol);

        assertThat(doc.playerCount()).isEqualTo(3);
        assertThat(doc.ranks()).containsEntry(StatKeys.DEATHS, 2);
        assertThat(doc.ranks()).containsEntry(StatKeys.JUMPS, 1);
    }

    @Test
    void wholeValuesAreWholeNumbersAndFractionsStay() {
        var stored = new LinkedHashMap<String, Double>();
        stored.put(StatKeys.DEATHS, 3.0);
        stored.put(StatKeys.DAMAGE_DEALT, 25.5);

        PlayerStats doc = stats(player(1, "Alice", 0L, stored, Map.of("walk", 12.0, "sprint", 0.25), Map.of()));

        assertThat(doc.stats()).containsEntry(StatKeys.DEATHS, 3L).containsEntry(StatKeys.DAMAGE_DEALT, 25.5);
        assertThat(doc.distanceByMode()).containsEntry("walk", 12L).containsEntry("sprint", 0.25);
    }

    @Test
    void favouritesAreCappedAtFiveMostFirst() {
        List<Tally> mined = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            mined.add(new Tally("minecraft:b" + i, "B" + i, i));
        }

        PlayerStats doc = stats(player(1, "Alice", 0L, Map.of(), Map.of(), Map.of("mined", mined)));

        assertThat(doc.favorites().get("mined")).extracting(Tally::count).containsExactly(7L, 6L, 5L, 4L, 3L);
    }
}
