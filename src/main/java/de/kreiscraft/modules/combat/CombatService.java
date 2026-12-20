package de.kreiscraft.modules.combat;

import java.time.Duration;
import java.util.UUID;

public interface CombatService {

    boolean isInCombat(UUID uuid);

    /** Fast check for whether any player currently has an active combat tag. */
    default boolean hasActiveTags() {
        return true;
    }

    Duration remaining(UUID uuid);

    void tag(UUID uuid, Duration duration);

    void clear(UUID uuid);
}
