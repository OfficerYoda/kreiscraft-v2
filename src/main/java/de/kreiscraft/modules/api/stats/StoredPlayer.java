package de.kreiscraft.modules.api.stats;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A player row with all stored statistics.
 *
 * @param firstJoinedAt epoch milliseconds
 * @param lastSeenAt epoch milliseconds, {@code null} while the player is online
 */
public record StoredPlayer(UUID uuid, String name, long firstJoinedAt, Long lastSeenAt, boolean hidden,
        Map<String, Double> stats, Map<String, Double> distanceByMode, Map<String, List<Tally>> tallies) {

    public boolean online() {
        return lastSeenAt == null;
    }

    public double stat(String key) {
        return stats.getOrDefault(key, 0.0);
    }
}
