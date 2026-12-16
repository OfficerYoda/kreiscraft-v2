package de.kreiscraft.modules.startsequence;

import org.bukkit.World;

public interface StartSequenceService {

    boolean hasStarted();

    /** Renders the countdown, then expands the world border of the given world in two phases: a
     * slow expansion to the phase 1 distance, then an instant jump to the target size.
     *
     * @throws IllegalStateException if the season has already started (call {@link #reset()} first)
     */
    void trigger(World world);

    void reset();
}
