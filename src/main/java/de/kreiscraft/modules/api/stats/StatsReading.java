package de.kreiscraft.modules.api.stats;

import java.util.List;
import java.util.Map;

/**
 * One player's statistics in API units, free of Bukkit.
 *
 * @param stats value per {@link StatKeys} key
 * @param distanceByMode blocks per distance mode
 * @param tallies favourites per list ({@code mined}, {@code placed}, {@code killed}, {@code bred});
 *     only the lists present are replaced when stored
 */
public record StatsReading(Map<String, Double> stats, Map<String, Double> distanceByMode,
        Map<String, List<Tally>> tallies) {

    public StatsReading {
        stats = Map.copyOf(stats);
        distanceByMode = Map.copyOf(distanceByMode);
        tallies = Map.copyOf(tallies);
    }

    public static StatsReading of(Map<String, Double> stats) {
        return new StatsReading(stats, Map.of(), Map.of());
    }
}
