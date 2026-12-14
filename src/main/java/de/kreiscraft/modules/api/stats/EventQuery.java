package de.kreiscraft.modules.api.stats;

import java.util.UUID;

/**
 * A validated page request of the activity feed.
 *
 * @param limit 1 to 100
 * @param before cursor from a previous page, or {@code null} for the newest events
 * @param playerId only events whose subject or victim is this player, or {@code null}
 * @param type only events of this type, or {@code null}
 */
public record EventQuery(int limit, String before, UUID playerId, String type) {

    public static final int DEFAULT_LIMIT = 30;
    public static final int MAX_LIMIT = 100;

    public EventQuery {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be 1 to " + MAX_LIMIT);
        }
        if (type != null && !ActivityEvent.isType(type)) {
            throw new IllegalArgumentException("unknown type " + type);
        }
        if (before != null && EventCursor.decode(before).isEmpty()) {
            throw new IllegalArgumentException("malformed cursor");
        }
    }
}
