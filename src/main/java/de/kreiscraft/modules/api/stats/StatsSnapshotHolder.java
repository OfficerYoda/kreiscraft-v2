package de.kreiscraft.modules.api.stats;

/**
 * Atomic hand-over point between the stats writer and the HTTP handlers. Handlers read
 * {@link #current()} and never call Bukkit; {@code null} means the stats are not ready or disabled.
 */
public final class StatsSnapshotHolder {

    private volatile StatsSnapshot current;

    /** The latest snapshot, or {@code null} while the stats are not ready or disabled. */
    public StatsSnapshot current() {
        return current;
    }

    public void publish(StatsSnapshot snapshot) {
        this.current = snapshot;
    }

    public void clear() {
        this.current = null;
    }
}
