package de.kreiscraft.modules.api.stats;

import de.kreiscraft.core.scheduler.Scheduler;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bukkit-free core of the stats feature: applies player changes to the {@link StatsStore} and
 * republishes the {@link StatsSnapshot}. Every method hands its work to the single-threaded
 * {@code writer} so the main thread never blocks on SQLite and writes stay ordered.
 *
 * <p>Republishing is debounced: a write only marks the snapshot stale and schedules one trailing
 * rebuild after {@link #DEFAULT_REBUILD_DELAY}; writes within that window share it. Nothing
 * publishes sooner, so served snapshots lag writes by up to the delay.
 */
public final class StatsService {

    /** How long after the first write of a burst the snapshot is rebuilt. */
    public static final Duration DEFAULT_REBUILD_DELAY = Duration.ofSeconds(2);

    private final StatsStore store;
    private final StatsSnapshotHolder holder;
    private final Set<UUID> excluded;
    private final Executor writer;
    private final Clock clock;
    private final Logger logger;
    private final Scheduler scheduler;
    private final Duration rebuildDelay;
    private final Object rebuildLock = new Object();
    private Scheduler.Task pendingRebuild;
    private boolean closed;
    private final EventLog events;
    private volatile Set<UUID> banned = Set.of();
    private volatile Set<UUID> hidden = Set.of();
    private final List<Consumer<ActivityEvent>> eventListeners = new CopyOnWriteArrayList<>();
    private volatile boolean ready;

    public StatsService(StatsStore store, StatsSnapshotHolder holder, Set<UUID> excluded, Executor writer,
            Clock clock, Logger logger, Scheduler scheduler, Duration rebuildDelay) {
        this.store = store;
        this.holder = holder;
        this.excluded = Set.copyOf(excluded);
        this.writer = writer;
        this.clock = clock;
        this.logger = logger;
        this.scheduler = scheduler;
        this.rebuildDelay = rebuildDelay;
        this.events = new EventLog(store, this::ineligibleFromEvents);
    }

    /**
     * Closes sessions a crash left open. The endpoints stay unavailable until {@link #sweepFinished()}.
     *
     * @param onlineNow players actually online right now
     */
    public void initialize(Set<UUID> onlineNow) {
        Set<UUID> online = Set.copyOf(onlineNow);
        run("initialise stats", () -> {
            store.closeStaleSessions(online, clock.millis());
            hidden = Set.copyOf(store.hiddenPlayers());
        });
    }

    /**
     * Marks the first sweep after startup as done and publishes the first snapshot, which is what
     * makes the endpoints ready. Queued behind every write of the sweep.
     */
    public void sweepFinished() {
        run("publish the first snapshot", () -> {
            ready = true;
            snapshotChanged();
        });
    }

    /** Raw player reading handed from the main thread so {@link StatsMapper#map} runs on the writer. */
    record RawPlayerRefresh(UUID uuid, String name, long firstJoinedAt, Long lastSeenAt, RawStats raw,
            StatsMapper mapper) {
    }

    /**
     * Stores freshly read players (sweeps, online refresh) in one write and republishes once,
     * however many players the batch holds.
     */
    public void playersRefreshed(List<PlayerRefresh> refreshes) {
        if (refreshes.isEmpty()) {
            return;
        }
        List<PlayerRefresh> batch = List.copyOf(refreshes);
        run("store stats of " + batch.size() + " players", () -> {
            store.recordRefreshes(batch);
            snapshotChanged();
        });
    }

    /** Maps raw readings on the writer thread and stores them in one transaction. */
    void rawPlayersRefreshed(List<RawPlayerRefresh> refreshes) {
        if (refreshes.isEmpty()) {
            return;
        }
        List<RawPlayerRefresh> batch = List.copyOf(refreshes);
        run("store stats of " + batch.size() + " players", () -> {
            List<PlayerRefresh> mapped = new ArrayList<>(batch.size());
            for (RawPlayerRefresh r : batch) {
                mapped.add(new PlayerRefresh(r.uuid(), r.name(), r.firstJoinedAt(), r.lastSeenAt(),
                        r.mapper().map(r.raw())));
            }
            store.recordRefreshes(mapped);
            snapshotChanged();
        });
    }

    public void playerJoined(UUID uuid, String name, long firstJoinedAt) {
        run("record join of " + name, () -> {
            store.recordJoin(uuid, name, firstJoinedAt);
            snapshotChanged();
        });
    }

    public void playerQuit(UUID uuid, String name, long firstJoinedAt, StatsReading reading) {
        long seenAt = clock.millis();
        run("record quit of " + name, () -> {
            store.recordQuit(uuid, name, firstJoinedAt, reading, seenAt);
            snapshotChanged();
        });
    }

    /** Maps the quit reading on the writer thread before storing it. */
    void playerQuit(UUID uuid, String name, long firstJoinedAt, RawStats raw, StatsMapper mapper) {
        long seenAt = clock.millis();
        run("record quit of " + name, () -> {
            store.recordQuit(uuid, name, firstJoinedAt, mapper.map(raw), seenAt);
            snapshotChanged();
        });
    }

    /** Stores freshly read statistics for a player who is already known (sweeps, online refresh). */
    public void statsRefreshed(UUID uuid, StatsReading reading) {
        run("store stats of " + uuid, () -> {
            store.replaceStats(uuid, reading);
            snapshotChanged();
        });
    }

    /**
     * Replaces the server's ban list (uuids of banned profiles). Banned players leave the snapshot
     * and the feed until they are unbanned; republishes only when the list changed. Call it before
     * {@link #sweepFinished()} so the first snapshot already honours the bans.
     */
    public void bannedPlayers(Set<UUID> bannedNow) {
        Set<UUID> next = Set.copyOf(bannedNow);
        run("update the ban list", () -> {
            if (!next.equals(banned)) {
                banned = next;
                snapshotChanged();
            }
        });
    }

    /**
     * Hides or unhides a stored player, by exact name (case-insensitive) or uuid. The eligibility
     * checks change at once, the snapshot with the next rebuild. {@code done} runs on the writer thread.
     */
    public void setHidden(String target, boolean hide, Consumer<VisibilityResult> done) {
        run("change visibility of " + target, () -> {
            var found = store.findPlayer(target);
            if (found.isEmpty()) {
                done.accept(VisibilityResult.unknown());
                return;
            }
            KnownPlayer player = found.get();
            VisibilityResult.Status status = VisibilityResult.Status.UNCHANGED;
            if (player.hidden() != hide) {
                store.setHidden(player.uuid(), hide);
                hidden = Set.copyOf(store.hiddenPlayers());
                snapshotChanged();
                status = VisibilityResult.Status.CHANGED;
            }
            done.accept(new VisibilityResult(status, player.uuid(), player.name()));
        });
    }

    /**
     * Whether the player may appear in stats and the feed: not hidden, not in
     * {@code modules.api.stats.exclude} and not banned. Cheap and thread-safe.
     */
    public boolean isEligible(UUID uuid) {
        return !excluded.contains(uuid) && !banned.contains(uuid) && !hidden.contains(uuid);
    }

    /** Counts one animal of {@code entityId} ({@code minecraft:cow}) bred by the player. */
    public void animalBred(UUID uuid, String entityId) {
        run("count a bred animal for " + uuid, () -> {
            store.incrementTally(uuid, Tallies.BRED, entityId, StatsMapper.displayName(entityId));
            snapshotChanged();
        });
    }

    /**
     * Takes the snapshot away so the endpoints answer 503 until the next {@link #sweepFinished()}.
     * Completes once the writer has done so. A rebuild still pending is skipped, as rebuilds only
     * publish while the stats are ready.
     */
    public CompletableFuture<Void> suspendPublishing() {
        return call(() -> {
            ready = false;
            holder.clear();
        });
    }

    /** Writes a copy of the database to {@code target}. Completes after every earlier write. */
    public CompletableFuture<Void> backupTo(Path target) {
        return call(() -> store.backupTo(target));
    }

    /** Empties the cached statistics and the activity feed ({@link StatsStore#clearAll()}). Completes when done. */
    public CompletableFuture<Void> clearAll() {
        return call(store::clearAll);
    }

    private CompletableFuture<Void> call(StoreWork work) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        writer.execute(() -> {
            try {
                work.run();
                done.complete(null);
            } catch (StatsStoreException | RuntimeException e) {
                done.completeExceptionally(e);
            }
        });
        return done;
    }

    /** The stored activity feed (read side). Call off the main thread. */
    public EventLog events() {
        return events;
    }

    /**
     * Appends an event to the feed. Thread-safe and non-blocking: the insert runs on the writer,
     * then every {@link #addEventListener listener} gets the stored event. Events of ineligible
     * players (hidden, excluded or banned, as subject or victim) are dropped.
     */
    public void eventOccurred(NewActivityEvent event) {
        if (excluded.contains(event.subject()) || event.victim() != null && excluded.contains(event.victim())) {
            return;
        }
        run("record " + event.type() + " event", () -> {
            if (!isEligible(event.subject()) || event.victim() != null && !isEligible(event.victim())) {
                return;
            }
            ActivityEvent stored = events.append(event);
            for (Consumer<ActivityEvent> listener : eventListeners) {
                try {
                    listener.accept(stored);
                } catch (RuntimeException e) {
                    logger.log(Level.WARNING, "stats: event listener failed", e);
                }
            }
        });
    }

    /**
     * Subscribes to stored events, for streaming them live. Called on the writer thread right after
     * the insert committed, so {@link ActivityEvent#id()} is final and the event is already
     * visible to {@code GET /records/feed}. Listeners must not block.
     */
    public void addEventListener(Consumer<ActivityEvent> listener) {
        eventListeners.add(listener);
    }

    /**
     * Stops publishing: cancels the pending rebuild and ignores later writes. Call it before the
     * writer shuts down.
     */
    public void close() {
        synchronized (rebuildLock) {
            closed = true;
            if (pendingRebuild != null) {
                pendingRebuild.cancel();
                pendingRebuild = null;
            }
        }
    }

    /** Marks the snapshot stale and schedules the trailing rebuild unless one is already pending. */
    private void snapshotChanged() {
        synchronized (rebuildLock) {
            if (closed || pendingRebuild != null) {
                return;
            }
            pendingRebuild = scheduler.runLater(rebuildDelay, this::queuePendingRebuild);
        }
    }

    private void queuePendingRebuild() {
        try {
            writer.execute(this::runPendingRebuild);
        } catch (RejectedExecutionException e) {
            logger.fine("stats: writer already stopped, skipping the pending snapshot rebuild");
        }
    }

    private void runPendingRebuild() {
        synchronized (rebuildLock) {
            if (closed) {
                return;
            }
            pendingRebuild = null;
        }
        try {
            rebuildSnapshot();
        } catch (StatsStoreException | RuntimeException e) {
            logger.log(Level.WARNING, "stats: failed to publish the snapshot", e);
        }
    }

    /**
     * Reloads every player from the store and swaps in a new snapshot, once the first sweep has
     * finished and while publishing is not suspended. Runs on the writer.
     */
    private void rebuildSnapshot() throws StatsStoreException {
        if (!ready) {
            return;
        }
        holder.publish(StatsSnapshot.build(store.loadPlayers(), excluded, banned));
    }

    /** Excluded and banned players, which {@link EventLog} filters on top of the hidden flag. */
    private Set<UUID> ineligibleFromEvents() {
        Set<UUID> banNow = banned;
        if (banNow.isEmpty()) {
            return excluded;
        }
        Set<UUID> all = new HashSet<>(excluded);
        all.addAll(banNow);
        return all;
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
