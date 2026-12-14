package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Rank of every eligible player for every stat key. Players are ordered by value descending, then
 * name (case-insensitive), then uuid; equal values share a rank and the next rank skips (1, 2, 2,
 * 4). Zero values are ranked too, so every player has a rank for every key.
 */
public final class StatRankings {

    private static final Comparator<StoredPlayer> BY_NAME = Comparator
            .comparing((StoredPlayer p) -> p.name().toLowerCase(Locale.ROOT)).thenComparing(StoredPlayer::name)
            .thenComparing(StoredPlayer::uuid);

    private final int playerCount;
    private final Map<String, List<StoredPlayer>> orders;
    private final Map<String, Map<UUID, Integer>> ranks;

    private StatRankings(int playerCount, Map<String, List<StoredPlayer>> orders,
            Map<String, Map<UUID, Integer>> ranks) {
        this.playerCount = playerCount;
        this.orders = orders;
        this.ranks = ranks;
    }

    /** Ranks {@code eligible} players. Hidden and excluded players must already be removed. */
    public static StatRankings of(List<StoredPlayer> eligible) {
        Map<String, List<StoredPlayer>> orders = new HashMap<>();
        Map<String, Map<UUID, Integer>> ranks = new HashMap<>();
        for (String key : StatKeys.ALL) {
            List<StoredPlayer> order = new ArrayList<>(eligible);
            order.sort(Comparator.comparingDouble((StoredPlayer p) -> p.stat(key)).reversed().thenComparing(BY_NAME));
            Map<UUID, Integer> rankOf = new HashMap<>();
            int rank = 0;
            for (int i = 0; i < order.size(); i++) {
                if (i == 0 || order.get(i).stat(key) != order.get(i - 1).stat(key)) {
                    rank = i + 1;
                }
                rankOf.put(order.get(i).uuid(), rank);
            }
            orders.put(key, List.copyOf(order));
            ranks.put(key, Map.copyOf(rankOf));
        }
        return new StatRankings(eligible.size(), Map.copyOf(orders), Map.copyOf(ranks));
    }

    /** Number of ranked players. */
    public int playerCount() {
        return playerCount;
    }

    /** The 1-based competition rank of a ranked player for {@code key}. */
    public int rank(UUID player, String key) {
        return ranks.get(key).get(player);
    }

    /** Every ranked player for {@code key}, best first. */
    public List<StoredPlayer> order(String key) {
        return orders.get(key);
    }
}
