package de.kreiscraft.modules.api.stats;

import java.util.UUID;

/**
 * A freshly read player, as handed from the main thread to the writer by sweeps and the online
 * refresh.
 *
 * @param firstJoinedAt epoch milliseconds
 * @param lastSeenAt epoch milliseconds used only when the player is not stored yet; {@code null}
 *     creates them as online. A known player keeps their stored session state.
 */
public record PlayerRefresh(UUID uuid, String name, long firstJoinedAt, Long lastSeenAt, StatsReading reading) {
}
