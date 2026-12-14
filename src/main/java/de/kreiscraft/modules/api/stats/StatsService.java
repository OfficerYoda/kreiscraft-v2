package de.kreiscraft.modules.api.stats;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bukkit-free core of the stats feature: applies player changes to the {@link StatsStore} and
 * republishes the {@link StatsSnapshot}. Every method hands its work to the single-threaded
 * {@code writer} so the main thread never blocks on SQLite and writes stay ordered.
 *
 * <p>Other tickets extend this class: {@link #statsRefreshed} for sweeps, new store methods for
 * recorded events. After any change, call {@link #rebuildSnapshot()}.
 */
public final class StatsService {

    private final StatsStore store;
    private final StatsSnapshotHolder holder;
    private final Set<UUID> excluded;
    private final Executor writer;
    private final Clock clock;
    private final Logger logger;

    public StatsService(StatsStore store, StatsSnapshotHolder holder, Set<UUID> excluded, Executor writer,
            Clock clock, Logger logger) {
        this.store = store;
        this.holder = holder;
        this.excluded = Set.copyOf(excluded);
        this.writer = writer;
        this.clock = clock;
        this.logger = logger;
    }

    /**
     * Closes sessions a crash left open and publishes the first snapshot, which is what makes the
     * endpoints ready.
     *
     * @param onlineNow players actually online right now
     */
    public void initialize(Set<UUID> onlineNow) {
        Set<UUID> online = Set.copyOf(onlineNow);
        run("initialise stats", () -> {
            store.closeStaleSessions(online, clock.millis());
            rebuildSnapshot();
        });
    }

    public void playerJoined(UUID uuid, String name, long firstJoinedAt) {
        run("record join of " + name, () -> {
            store.recordJoin(uuid, name, firstJoinedAt);
            rebuildSnapshot();
        });
    }

    public void playerQuit(UUID uuid, String name, long firstJoinedAt, StatsReading reading) {
        long seenAt = clock.millis();
        run("record quit of " + name, () -> {
            store.recordQuit(uuid, name, firstJoinedAt, reading, seenAt);
            rebuildSnapshot();
        });
    }

    /** Stores freshly read statistics for a player who is already known (sweeps, online refresh). */
    public void statsRefreshed(UUID uuid, StatsReading reading) {
        run("store stats of " + uuid, () -> {
            store.replaceStats(uuid, reading);
            rebuildSnapshot();
        });
    }

    /** Counts one animal of {@code entityId} ({@code minecraft:cow}) bred by the player. */
    public void animalBred(UUID uuid, String entityId) {
        run("count a bred animal for " + uuid, () -> {
            store.incrementTally(uuid, Tallies.BRED, entityId, StatsMapper.displayName(entityId));
            rebuildSnapshot();
        });
    }

    /** Reloads every player from the store and swaps in a new snapshot. Runs on the writer. */
    void rebuildSnapshot() throws StatsStoreException {
        holder.publish(StatsSnapshot.build(store.loadPlayers(), excluded));
    }

    private void run(String what, StoreWork work) {
        writer.execute(() -> {
            try {
                work.run();
            } catch (StatsStoreException | RuntimeException e) {
                logger.log(Level.WARNING, "stats: failed to " + what, e);
            }
        });
    }

    @FunctionalInterface
    private interface StoreWork {
        void run() throws StatsStoreException;
    }
}
