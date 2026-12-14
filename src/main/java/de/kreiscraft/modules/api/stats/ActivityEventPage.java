package de.kreiscraft.modules.api.stats;

import java.util.List;

/**
 * The {@code ActivityEventPage} schema.
 *
 * @param nextCursor pass as {@code before} for the next page; {@code null} on the last page
 */
public record ActivityEventPage(List<ActivityEvent> events, String nextCursor) {
}
