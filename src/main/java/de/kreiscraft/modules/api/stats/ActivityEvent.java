package de.kreiscraft.modules.api.stats;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The {@code ActivityEvent} schema of {@code GET /stats/events}: one stored event as the website
 * sees it. {@code playerId} and {@code playerName} are the subject; optional fields are omitted
 * from the JSON when they do not apply to the type.
 *
 * @param id the database sequence number as a string
 * @param at ISO-8601 UTC timestamp
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActivityEvent(String id, String type, String playerId, String playerName, String at, String text,
        String cause, String killerName, PlayerRef victim, String weapon, Advancement advancement) {

    public static final String DEATH = "death";
    public static final String PVP_KILL = "pvp_kill";
    public static final String ADVANCEMENT = "advancement";

    /** The {@code PlayerRef} schema. */
    public record PlayerRef(String playerId, String playerName) {
    }

    /** The {@code advancement} object of an advancement event; {@code frame} is task, goal or challenge. */
    public record Advancement(String key, String title, String frame) {
    }

    static boolean isType(String type) {
        return DEATH.equals(type) || PVP_KILL.equals(type) || ADVANCEMENT.equals(type);
    }
}
