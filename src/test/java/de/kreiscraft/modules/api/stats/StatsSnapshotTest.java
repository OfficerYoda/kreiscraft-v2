package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StatsSnapshotTest {

    private static StoredPlayer player(int n, String name, Long lastSeen, boolean hidden, double playtime,
            double deaths) {
        return new StoredPlayer(new UUID(0, n), name, 1_000L, lastSeen, hidden,
                Map.of(StatKeys.PLAYTIME_SECONDS, playtime, StatKeys.DEATHS, deaths), Map.of(), Map.of());
    }

    @Test
    void summariesAreSortedByNameIgnoringCase() {
        var snapshot = StatsSnapshot.build(List.of(
                player(1, "bob", 0L, false, 0, 0),
                player(2, "Alice", 0L, false, 0, 0),
                player(3, "Carol", 0L, false, 0, 0)), Set.of());

        assertThat(snapshot.summaries()).extracting(PlayerSummary::name).containsExactly("Alice", "bob", "Carol");
    }

    @Test
    void summaryCarriesPlaytimeDeathsAndLastSeen() {
        var snapshot = StatsSnapshot.build(List.of(
                player(1, "Alice", 1_700_000_000_123L, false, 3600.4, 7)), Set.of());

        PlayerSummary alice = snapshot.summaries().getFirst();
        assertThat(alice.uuid()).isEqualTo(new UUID(0, 1).toString());
        assertThat(alice.online()).isFalse();
        assertThat(alice.lastSeenAt()).isEqualTo(Instant.ofEpochMilli(1_700_000_000_123L).toString());
        assertThat(alice.playtimeSeconds()).isEqualTo(3600L);
        assertThat(alice.deaths()).isEqualTo(7);
    }

    @Test
    void onlinePlayerHasNoLastSeen() {
        var snapshot = StatsSnapshot.build(List.of(player(1, "Alice", null, false, 0, 0)), Set.of());

        PlayerSummary alice = snapshot.summaries().getFirst();
        assertThat(alice.online()).isTrue();
        assertThat(alice.lastSeenAt()).isNull();
    }

    @Test
    void missingStatsDefaultToZero() {
        var bare = new StoredPlayer(new UUID(0, 1), "Alice", 1_000L, 5L, false, Map.of(), Map.of(), Map.of());

        PlayerSummary alice = StatsSnapshot.build(List.of(bare), Set.of()).summaries().getFirst();

        assertThat(alice.playtimeSeconds()).isZero();
        assertThat(alice.deaths()).isZero();
    }

    @Test
    void hiddenAndExcludedPlayersAppearNowhere() {
        var snapshot = StatsSnapshot.build(List.of(
                player(1, "Alice", 0L, false, 0, 0),
                player(2, "Hidden", 0L, true, 0, 0),
                player(3, "Excluded", 0L, false, 0, 0)), Set.of(new UUID(0, 3)));

        assertThat(snapshot.summaries()).extracting(PlayerSummary::name).containsExactly("Alice");
        assertThat(snapshot.players()).extracting(StoredPlayer::name).containsExactly("Alice");
    }

    @Test
    void bannedPlayersAppearNowhereAndRanksCloseUp() {
        var snapshot = StatsSnapshot.build(List.of(
                player(1, "Alice", 0L, false, 100, 0),
                player(2, "Banned", 0L, false, 300, 0),
                player(3, "Hidden", 0L, true, 200, 0),
                player(4, "Excluded", 0L, false, 250, 0),
                player(5, "Bob", 0L, false, 50, 0)), Set.of(new UUID(0, 4)), Set.of(new UUID(0, 2)));

        assertThat(snapshot.summaries()).extracting(PlayerSummary::name).containsExactly("Alice", "Bob");
        assertThat(snapshot.lookup().find("Banned")).isEmpty();
        assertThat(snapshot.lookup().find(new UUID(0, 2).toString())).isEmpty();
        assertThat(snapshot.rankings().playerCount()).isEqualTo(2);
        assertThat(snapshot.rankings().rank(new UUID(0, 1), StatKeys.PLAYTIME_SECONDS)).isEqualTo(1);
        assertThat(snapshot.rankings().rank(new UUID(0, 5), StatKeys.PLAYTIME_SECONDS)).isEqualTo(2);
    }

    @Test
    void holderIsNotReadyUntilASnapshotIsPublished() {
        var holder = new StatsSnapshotHolder();
        assertThat(holder.current()).isNull();

        var snapshot = StatsSnapshot.build(List.of(), Set.of());
        holder.publish(snapshot);

        assertThat(holder.current()).isSameAs(snapshot);
        holder.clear();
        assertThat(holder.current()).isNull();
    }
}
