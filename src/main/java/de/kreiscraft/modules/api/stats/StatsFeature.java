package de.kreiscraft.modules.api.stats;

import de.kreiscraft.core.event.EventBus;
import de.kreiscraft.core.scheduler.Scheduler;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;

/**
 * Lifecycle and wiring of the stats feature: opens the database (migrating it first), starts the
 * collector and the background refresh, and publishes snapshots once the first sweep has finished.
 * If the feature is disabled or the database cannot be used, nothing runs and {@link #snapshots()}
 * stays empty, so the endpoints answer {@code 503 stats_unavailable} while the rest of the plugin
 * keeps working.
 */
public final class StatsFeature {

    private final StatsSnapshotHolder snapshots = new StatsSnapshotHolder();
    private final Logger logger;
    private StatsStore store;
    private volatile StatsService service;
    private StatsCollector collector;
    private EventRecorder recorder;
    private StatsRefresher refresher;
    private ExecutorService writer;
    private final List<Runnable> stopHooks = new ArrayList<>();

    private StatsFeature(Logger logger) {
        this.logger = logger;
    }

    /** A feature that is not running; its endpoints answer 503. */
    public static StatsFeature unavailable() {
        return new StatsFeature(Logger.getLogger(StatsFeature.class.getName()));
    }

    /**
     * Starts the feature. With {@code enabled: false} the database is never opened and no
     * listener is registered. A database that is too new or fails to migrate is logged and
     * leaves the feature unavailable instead of throwing.
     */
    public static StatsFeature start(StatsConfig config, Path dataFolder, Server server, Scheduler scheduler,
            EventBus events, Logger logger, Clock clock) {
        StatsFeature feature = new StatsFeature(logger);
        if (!config.enabled()) {
            logger.info("Stats are disabled (modules.api.stats.enabled: false)");
            return feature;
        }
        Path file = dataFolder.resolve("stats.db");
        try {
            feature.store = StatsStore.open(file, MigrationSet.bundled());
        } catch (StatsStoreException e) {
            logger.log(Level.SEVERE, "Stats are disabled until the problem is fixed: " + e.getMessage(), e);
            return feature;
        }
        feature.writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "kreiscraft-stats-writer");
            thread.setDaemon(true);
            return thread;
        });
        Set<UUID> excluded = new HashSet<>(config.exclude());
        feature.service = new StatsService(feature.store, feature.snapshots, excluded, feature.writer, clock, logger,
                scheduler, StatsService.DEFAULT_REBUILD_DELAY);
        feature.collector = new StatsCollector(feature.service, clock, config, server);

        Set<UUID> online = new HashSet<>();
        for (Player player : server.getOnlinePlayers()) {
            online.add(player.getUniqueId());
        }
        feature.service.initialize(online);
        for (Player player : server.getOnlinePlayers()) {
            feature.collector.playerOnline(player);
        }
        events.register(feature.collector);
        feature.recorder = new EventRecorder(feature.service::eventOccurred, clock);
        events.register(feature.recorder);
        feature.refresher = new StatsRefresher(scheduler, server, feature.collector, feature.service, config,
                logger, clock);
        feature.refresher.start();
        return feature;
    }

    /** The holder the HTTP handlers read; empty while the feature is not ready or unavailable. */
    public StatsSnapshotHolder snapshots() {
        return snapshots;
    }

    /** The database, or {@code null} while the feature is unavailable. */
    public StatsStore store() {
        return store;
    }

    /** The write-side service, or {@code null} while the feature is unavailable. */
    public StatsService service() {
        return service;
    }

    /** The Bukkit collector, or {@code null} while the feature is unavailable. */
    public StatsCollector collector() {
        return collector;
    }

    /** The background refresh, or {@code null} while the feature is unavailable. */
    StatsRefresher refresher() {
        return refresher;
    }

    /**
     * The activity feed, or {@code null} while the feature is unavailable. To follow new events
     * live, subscribe with {@link StatsService#addEventListener}.
     */
    public EventLog events() {
        StatsService current = service;
        return current == null ? null : current.events();
    }

    /** Runs {@code hook} first when the feature stops, so dependent work can wind down. */
    void onStop(Runnable hook) {
        stopHooks.add(hook);
    }

    /** Stops the listeners, finishes pending writes and closes the database. Idempotent. */
    public void stop() {
        stopHooks.forEach(Runnable::run);
        stopHooks.clear();
        if (refresher != null) {
            refresher.stop();
            refresher = null;
        }
        if (collector != null) {
            HandlerList.unregisterAll(collector);
            collector = null;
        }
        if (recorder != null) {
            HandlerList.unregisterAll(recorder);
            recorder = null;
        }
        if (service != null) {
            service.close();
        }
        if (writer != null) {
            writer.shutdown();
            try {
                if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                    logger.warning("Stats writer did not finish within 5 seconds");
                    writer.shutdownNow();
                }
            } catch (InterruptedException e) {
                writer.shutdownNow();
                Thread.currentThread().interrupt();
            }
            writer = null;
        }
        if (store != null) {
            store.close();
            store = null;
        }
        service = null;
        snapshots.clear();
    }

    /** Blocks until every queued write has run. For tests. */
    void awaitIdle() throws Exception {
        if (writer != null) {
            writer.submit(() -> {
            }).get(5, TimeUnit.SECONDS);
        }
    }
}
