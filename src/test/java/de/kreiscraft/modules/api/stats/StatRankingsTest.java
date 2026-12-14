package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StatRankingsTest {

    private static StoredPlayer player(int n, String name, double deaths, double playtime) {
        return new StoredPlayer(new UUID(0, n), name, 0L, 0L, false,
                Map.of(StatKeys.DEATHS, deaths, StatKeys.PLAYTIME_SECONDS, playtime), Map.of(), Map.of());
    }

    private static int rank(StatRankings rankings, int n, String key) {
        return rankings.rank(new UUID(0, n), key);
    }

    @Test
    void higherValuesRankFirst() {
        var rankings = StatRankings.of(List.of(player(1, "A", 1, 0), player(2, "B", 5, 0), player(3, "C", 3, 0)));

        assertThat(rank(rankings, 2, StatKeys.DEATHS)).isEqualTo(1);
        assertThat(rank(rankings, 3, StatKeys.DEATHS)).isEqualTo(2);
        assertThat(rank(rankings, 1, StatKeys.DEATHS)).isEqualTo(3);
        assertThat(rankings.playerCount()).isEqualTo(3);
    }

    @Test
    void tiesShareTheRankAndTheNextRankSkips() {
        var rankings = StatRankings.of(List.of(player(1, "A", 9, 0), player(2, "B", 5, 0), player(3, "C", 5, 0),
                player(4, "D", 1, 0)));

        assertThat(List.of(1, 2, 3, 4)).extracting(n -> rank(rankings, n, StatKeys.DEATHS))
                .containsExactly(1, 2, 2, 4);
    }

    @Test
    void zeroValuesAreRankedSoEveryPlayerHasEveryRank() {
        var rankings = StatRankings.of(List.of(player(1, "A", 0, 0), player(2, "B", 0, 0), player(3, "C", 2, 0)));

        for (String key : StatKeys.ALL) {
            for (int n = 1; n <= 3; n++) {
                assertThat(rank(rankings, n, key)).as("%s of player %d", key, n).isBetween(1, 3);
            }
        }
        assertThat(rank(rankings, 1, StatKeys.DEATHS)).isEqualTo(2);
        assertThat(rank(rankings, 2, StatKeys.DEATHS)).isEqualTo(2);
        assertThat(rank(rankings, 1, StatKeys.JUMPS)).isEqualTo(1);
    }

    @Test
    void orderWithinATieIsByNameIgnoringCaseThenUuid() {
        var rankings = StatRankings.of(List.of(player(1, "bob", 5, 0), player(2, "Alice", 5, 0),
                player(3, "Zed", 5, 0)));

        assertThat(rankings.order(StatKeys.DEATHS)).extracting(StoredPlayer::name).containsExactly("Alice", "bob",
                "Zed");
    }

    @Test
    void identicalNamesFallBackToTheUuid() {
        var rankings = StatRankings.of(List.of(player(2, "Same", 5, 0), player(1, "Same", 5, 0)));

        assertThat(rankings.order(StatKeys.DEATHS)).extracting(StoredPlayer::uuid).containsExactly(new UUID(0, 1),
                new UUID(0, 2));
    }

    @Test
    void eachKeyIsRankedOnItsOwn() {
        var rankings = StatRankings.of(List.of(player(1, "A", 1, 100), player(2, "B", 9, 50)));

        assertThat(rank(rankings, 1, StatKeys.PLAYTIME_SECONDS)).isEqualTo(1);
        assertThat(rank(rankings, 1, StatKeys.DEATHS)).isEqualTo(2);
    }
}
