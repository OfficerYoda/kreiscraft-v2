package de.kreiscraft.modules.api.stats;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code StatsOverview} schema of {@code GET /records/overview}: server-wide sums and one
 * leaderboard per headline statistic. Built from a {@link StatsSnapshot}, so a leaderboard rank is
 * the same number as the player's rank on their profile.
 */
public record StatsOverview(int playerCount, int onlinePlayerCount, Map<String, Double> totals,
        Map<String, List<LeaderboardEntry>> leaderboards) {

    static final int LEADERBOARD_SIZE = 10;

    /** The statistics that have a leaderboard, in the order of the contract. */
    static final List<String> HEADLINE_KEYS = List.of(StatKeys.PLAYTIME_SECONDS, StatKeys.DEATHS,
            StatKeys.BLOCKS_MINED, StatKeys.MOB_KILLS, StatKeys.DISTANCE_BLOCKS, StatKeys.TOTEMS_USED,
            StatKeys.DAMAGE_DEALT, StatKeys.MEALS_EATEN, StatKeys.PLAYER_KILLS, StatKeys.BLOCKS_PLACED,
            StatKeys.TREES_CHOPPED, StatKeys.SNEAK_SECONDS);

    /** The statistics summed into {@code totals}. */
    static final List<String> TOTAL_KEYS = List.of(StatKeys.PLAYTIME_SECONDS, StatKeys.DEATHS,
            StatKeys.BLOCKS_MINED, StatKeys.BLOCKS_PLACED, StatKeys.DISTANCE_BLOCKS, StatKeys.DAMAGE_DEALT,
            StatKeys.DAMAGE_TAKEN, StatKeys.MOB_KILLS);

    /** One row of a leaderboard. */
    public record LeaderboardEntry(int rank, String playerId, String playerName, double value) {
    }

    static StatsOverview of(StatsSnapshot snapshot, int onlinePlayerCount) {
        return snapshot.overview(onlinePlayerCount);
    }

    static StatsOverview compute(List<StoredPlayer> players, StatRankings rankings, int onlinePlayerCount) {
        int totalKeyCount = TOTAL_KEYS.size();
        double[] sums = new double[totalKeyCount];
        for (StoredPlayer p : players) {
            for (int i = 0; i < totalKeyCount; i++) {
                sums[i] += p.stat(TOTAL_KEYS.get(i));
            }
        }
        Map<String, Double> totals = new LinkedHashMap<>();
        for (int i = 0; i < totalKeyCount; i++) {
            totals.put(TOTAL_KEYS.get(i), sums[i]);
        }
        Map<String, List<LeaderboardEntry>> boards = new LinkedHashMap<>();
        for (String key : HEADLINE_KEYS) {
            List<StoredPlayer> order = rankings.order(key);
            int limit = Math.min(LEADERBOARD_SIZE, order.size());
            List<LeaderboardEntry> entries = new java.util.ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                StoredPlayer p = order.get(i);
                entries.add(new LeaderboardEntry(rankings.rank(p.uuid(), key), p.uuid().toString(), p.name(),
                        p.stat(key)));
            }
            boards.put(key, List.copyOf(entries));
        }
        return new StatsOverview(rankings.playerCount(), onlinePlayerCount,
                java.util.Collections.unmodifiableMap(totals), java.util.Collections.unmodifiableMap(boards));
    }
}
