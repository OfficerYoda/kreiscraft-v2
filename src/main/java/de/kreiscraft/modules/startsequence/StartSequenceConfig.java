package de.kreiscraft.modules.startsequence;

import java.time.Duration;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * Configuration for the Start Sequence.
 *
 * <p>The border expands in two steps: a slow transition from the initial size to
 * {@code phase1Distance} at {@code phase1Speed} blocks per second, then an instant jump to
 * {@code targetBorderSize}. Distances are border sizes (the full width, as in Minecraft).
 */
@ConfigSerializable
public record StartSequenceConfig(
        Duration countdown,
        Double initialBorderSize,
        Double targetBorderSize,
        Double phase1Distance,
        Double phase1Speed) {

    public StartSequenceConfig {
        if (countdown == null) {
            countdown = Duration.ofSeconds(10);
        }
        if (initialBorderSize == null) {
            initialBorderSize = 50.0;
        }
        if (targetBorderSize == null) {
            targetBorderSize = 30_000_000.0;
        }
        if (phase1Distance == null) {
            phase1Distance = 5_000.0;
        }
        if (phase1Speed == null || phase1Speed <= 0.0) {
            phase1Speed = 20.0;
        }
    }
}
