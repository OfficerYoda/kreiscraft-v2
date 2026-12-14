package de.kreiscraft.modules.api.stats;

import java.util.UUID;

/**
 * An event about to be stored. Bukkit-free so recording can be tested without a server.
 *
 * @param at epoch milliseconds, taken when the event fired
 * @param subject the player who died, the killer, or the player who earned the advancement
 * @param victim the killed player of a {@code pvp_kill}, otherwise {@code null}
 * @param text sentence without the subject's name
 */
public record NewActivityEvent(String type, long at, UUID subject, UUID victim, String text, EventData data) {
}
