package de.kreiscraft.modules.api.stats;

import com.fasterxml.jackson.annotation.JsonInclude;

/** The type-specific part of a stored event, kept as JSON in the {@code data} column. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EventData(String cause, String killerName, String weapon, ActivityEvent.Advancement advancement) {
}
