package de.kreiscraft.modules.api.stats;

import java.util.UUID;

/**
 * Outcome of hiding or unhiding a player.
 *
 * @param uuid the resolved player, {@code null} for {@link Status#UNKNOWN_PLAYER}
 * @param name the player's latest known name, {@code null} for {@link Status#UNKNOWN_PLAYER}
 */
public record VisibilityResult(Status status, UUID uuid, String name) {

    public enum Status {
        /** The hidden flag changed and the snapshot was rebuilt. */
        CHANGED,
        /** The player already had the requested state. */
        UNCHANGED,
        /** No stored player matches the name or uuid. */
        UNKNOWN_PLAYER
    }

    static VisibilityResult unknown() {
        return new VisibilityResult(Status.UNKNOWN_PLAYER, null, null);
    }
}
