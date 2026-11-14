package de.kreiscraft.modules.dragonegg;

import java.time.Duration;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/** Operator-owned timing settings, separate from persisted egg custody and deadlines. */
@ConfigSerializable
public record DragonEggConfig(Duration pingInterval, Duration offlineDropDelay) {
    public DragonEggConfig {
        pingInterval = timing(pingInterval, Duration.ofMinutes(2));
        offlineDropDelay = timing(offlineDropDelay, Duration.ofHours(24));
    }

    private static Duration timing(Duration value, Duration fallback) {
        if (value == null) {
            return fallback;
        }
        if (value.compareTo(Duration.ofSeconds(1)) < 0 || value.compareTo(Duration.ofDays(365)) > 0) {
            throw new IllegalArgumentException("dragon egg timings must be between 1 second and 365 days");
        }
        return value;
    }
}
