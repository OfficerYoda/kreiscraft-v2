package de.kreiscraft.modules.api.stats;

import java.util.Arrays;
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
        return ofSorted(sortByName(eligible));
    }

    /** Ranks players already sorted by {@link StatsSnapshot#BY_NAME}. */
    static StatRankings ofSorted(List<StoredPlayer> sortedByName) {
        int n = sortedByName.size();
        StoredPlayer[] byName = sortedByName.toArray(StoredPlayer[]::new);
        int keyCount = StatKeys.ALL.size();
        Map<String, List<StoredPlayer>> orders = HashMap.newHashMap(keyCount);
        Map<String, Map<UUID, Integer>> ranks = HashMap.newHashMap(keyCount);
        double[] values = new double[n];
        Integer[] idx = new Integer[n];
        for (String key : StatKeys.ALL) {
            for (int i = 0; i < n; i++) {
                values[i] = byName[i].stat(key);
                idx[i] = i;
            }
            Arrays.sort(idx, (a, b) -> {
                int cmp = Double.compare(values[b], values[a]);
                return cmp != 0 ? cmp : Integer.compare(a, b);
            });
            StoredPlayer[] order = new StoredPlayer[n];
            Map<UUID, Integer> rankOf = HashMap.newHashMap(n);
            int rank = 0;
            double prev = 0;
            for (int i = 0; i < n; i++) {
                int p = idx[i];
                double v = values[p];
                if (i == 0 || v != prev) {
                    rank = i + 1;
                    prev = v;
                }
                order[i] = byName[p];
                rankOf.put(byName[p].uuid(), rank);
            }
            orders.put(key, List.of(order));
            ranks.put(key, Map.copyOf(rankOf));
        }
        return new StatRankings(n, Map.copyOf(orders), Map.copyOf(ranks));
    }

    /** Sorts players by {@link StatsSnapshot#BY_NAME}, precomputing lowercase names once. */
    static List<StoredPlayer> sortByName(List<StoredPlayer> players) {
        int n = players.size();
        if (n <= 1) {
            return List.copyOf(players);
        }
        StoredPlayer[] arr = players.toArray(StoredPlayer[]::new);
        String[] lowerNames = new String[n];
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) {
            lowerNames[i] = arr[i].name().toLowerCase(Locale.ROOT);
            idx[i] = i;
        }
        Arrays.sort(idx, (a, b) -> {
            int cmp = lowerNames[a].compareTo(lowerNames[b]);
            if (cmp != 0) {
                return cmp;
            }
            cmp = arr[a].name().compareTo(arr[b].name());
            if (cmp != 0) {
                return cmp;
            }
            return arr[a].uuid().compareTo(arr[b].uuid());
        });
        StoredPlayer[] sorted = new StoredPlayer[n];
        for (int i = 0; i < n; i++) {
            sorted[i] = arr[idx[i]];
        }
        return List.of(sorted);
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
