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
        StatRankings rankings = snapshot.rankings();
        Map<String, Double> totals = new LinkedHashMap<>();
        for (String key : TOTAL_KEYS) {
            totals.put(key, snapshot.players().stream().mapToDouble(p -> p.stat(key)).sum());
        }
        Map<String, List<LeaderboardEntry>> boards = new LinkedHashMap<>();
        for (String key : HEADLINE_KEYS) {
            boards.put(key, rankings.order(key).stream().limit(LEADERBOARD_SIZE)
                    .map(p -> new LeaderboardEntry(rankings.rank(p.uuid(), key), p.uuid().toString(), p.name(),
                            p.stat(key)))
                    .toList());
        }
        return new StatsOverview(rankings.playerCount(), onlinePlayerCount, totals, boards);
    }
}
