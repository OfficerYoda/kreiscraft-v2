package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PlayerLookupTest {

    private static StoredPlayer player(int n, String name, Long lastSeen) {
        return new StoredPlayer(new UUID(0, n), name, 0L, lastSeen, false, Map.of(), Map.of(), Map.of());
    }

    private final PlayerLookup lookup = PlayerLookup.of(List.of(player(1, "Alice", 5L), player(2, "Bob_2", null)));

    @Test
    void findsByUuidInAnyCase() {
        assertThat(lookup.find("00000000-0000-0000-0000-000000000001")).get().extracting(StoredPlayer::name)
                .isEqualTo("Alice");
        assertThat(lookup.find("00000000-0000-0000-0000-00000000000A")).isEmpty();
    }

    @Test
    void findsByExactUsernameIgnoringCase() {
        assertThat(lookup.find("alice")).get().extracting(StoredPlayer::uuid).isEqualTo(new UUID(0, 1));
        assertThat(lookup.find("BOB_2")).get().extracting(StoredPlayer::uuid).isEqualTo(new UUID(0, 2));
        assertThat(lookup.find("Alic")).isEmpty();
    }

    @Test
    void whenTwoPlayersShareANameTheOnlineOneWinsThenTheMostRecentlySeen() {
        var both = PlayerLookup.of(List.of(player(1, "Same", 5L), player(2, "same", 9L), player(3, "SAME", null)));
        var offline = PlayerLookup.of(List.of(player(1, "Same", 5L), player(2, "same", 9L)));

        assertThat(both.find("same")).get().extracting(StoredPlayer::uuid).isEqualTo(new UUID(0, 3));
        assertThat(offline.find("same")).get().extracting(StoredPlayer::uuid).isEqualTo(new UUID(0, 2));
    }

    @Test
    void segmentsAreValidWhenTheyLookLikeAUsernameOrAUuid() {
        assertThat(PlayerLookup.isValidSegment("Steve_1")).isTrue();
        assertThat(PlayerLookup.isValidSegment("a".repeat(16))).isTrue();
        assertThat(PlayerLookup.isValidSegment("00000000-0000-0000-0000-000000000001")).isTrue();
        assertThat(PlayerLookup.isValidSegment("a".repeat(17))).isFalse();
        assertThat(PlayerLookup.isValidSegment("bad name")).isFalse();
        assertThat(PlayerLookup.isValidSegment("§bold")).isFalse();
        assertThat(PlayerLookup.isValidSegment("1-2-3")).isFalse();
        assertThat(PlayerLookup.isValidSegment("")).isFalse();
    }
}
