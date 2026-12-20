package de.kreiscraft.modules.api.stats;

import de.kreiscraft.core.scheduler.Scheduler;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;

/**
 * Keeps stats current without anyone rejoining. Online players are read on the main thread (their
 * live {@code ServerStatsCounter} is in memory), while offline players' {@code <uuid>.json} files
 * are parsed once off the main thread via {@link OfflineStatsFiles} to avoid Paper's per-call file
 * re-parsing in {@code CraftOfflinePlayer#getStatistic}. Plain values are handed to
 * {@link StatsService}.
 *
 * <ul>
 *   <li>A <b>sweep</b> re-reads every known player at startup and every {@code sweep-hours}, at most
 *       {@code batch-size} roster entries per tick. The endpoints stay unavailable until the first
 *       sweep ends.
 *   <li>Every {@code refresh-seconds} every online player is re-read and the ban list is checked,
 *       because banned players leave the stats. The ban list is also read when each sweep ends.
 * </ul>
 */
final class StatsRefresher {

    static final Duration TICK = Duration.ofMillis(50);
    // ponytail: clock.millis() has 1ms resolution and stays deterministic with injected test Clocks;
    // switch to System.nanoTime() if sub-ms pacing ever matters.
    static final long TICK_BUDGET_MILLIS = 2L;

    private final Scheduler scheduler;
    private final Server server;
    private final StatsCollector collector;
    private final StatsService service;
    private final StatsConfig config;
    private final Logger logger;
    private final Clock clock;
    private final List<Scheduler.Task> timers = new ArrayList<>();
    private ActiveSweep activeSweep;
    private Scheduler.Task onlineTask;
    private boolean sweepReported;
    private boolean paused;
    private boolean stopped;
    private Runnable freshSweepDone;

    StatsRefresher(Scheduler scheduler, Server server, StatsCollector collector, StatsService service,
            StatsConfig config, Logger logger, Clock clock) {
        this.scheduler = scheduler;
        this.server = server;
        this.collector = collector;
        this.service = service;
        this.config = config;
        this.logger = logger;
        this.clock = clock;
    }

    void start() {
        startSweep();
        Duration refresh = Duration.ofSeconds(config.refreshSeconds());
        timers.add(scheduler.runRepeating(refresh, refresh, this::refreshOnline));
        Duration sweep = Duration.ofHours(config.sweepHours());
        timers.add(scheduler.runRepeating(sweep, sweep, this::startSweep));
    }

    /** Cancels every task; a sweep or online refresh in progress is abandoned. */
    void stop() {
        stopped = true;
        timers.forEach(Scheduler.Task::cancel);
        timers.clear();
        cancelInFlight();
    }

    /**
     * Stops the online refresh and the sweeps, abandoning work in progress, until
     * {@link #resume()}. Used while a stats reset rewrites the data underneath.
     */
    void pause() {
        paused = true;
        cancelInFlight();
    }

    void resume() {
        paused = false;
    }

    /**
     * Resumes and re-reads every known player from scratch. Like the startup sweep, the endpoints
     * stay unavailable until it ends.
     *
     * @param onFinished runs on the main thread when the sweep has ended
     */
    void startFreshSweep(Runnable onFinished) {
        paused = false;
        cancelInFlight();
        sweepReported = false;
        freshSweepDone = onFinished;
        startSweep();
    }

    private void cancelInFlight() {
        if (activeSweep != null) {
            activeSweep.cancel();
            activeSweep = null;
        }
        if (onlineTask != null) {
            onlineTask.cancel();
            onlineTask = null;
        }
    }

    private void startSweep() {
        if (stopped || paused || activeSweep != null) {
            return;
        }
        Iterator<OfflinePlayer> roster;
        try {
            roster = Arrays.asList(server.getOfflinePlayers()).iterator();
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "stats: could not list known players for a sweep", e);
            finishSweep();
            return;
        }
        ActiveSweep sweep = new ActiveSweep(roster);
        activeSweep = sweep;
        sweep.tickTask = scheduler.runRepeating(TICK, TICK, () -> sweepBatch(sweep));
    }

    private void sweepBatch(ActiveSweep sweep) {
        if (sweep.cancelled.get()) {
            return;
        }
        if (!sweep.initialized) {
            sweep.initialized = true;
            sweep.statsDir = OfflineStatsFiles.locateExisting(server);
            if (sweep.statsDir != null) {
                sweep.schema = collector.offlineSchema();
            }
        }
        List<StatsService.RawPlayerRefresh> syncBatch = new ArrayList<>();
        List<StatsCollector.OfflineMetadata> offlineBatch = new ArrayList<>();
        long deadline = clock.millis() + TICK_BUDGET_MILLIS;
        int limit = config.batchSize();
        for (int read = 0; read < limit && sweep.roster.hasNext(); read++) {
            OfflinePlayer player = sweep.roster.next();
            if (sweep.statsDir == null || player.isOnline()) {
                StatsService.RawPlayerRefresh refresh = readQuietly(player);
                if (refresh != null) {
                    syncBatch.add(refresh);
                }
            } else {
                StatsCollector.OfflineMetadata meta = readOfflineMetadataQuietly(player);
                if (meta != null) {
                    offlineBatch.add(meta);
                }
            }
            if (clock.millis() >= deadline) {
                break;
            }
        }
        service.rawPlayersRefreshed(syncBatch);
        if (!sweep.roster.hasNext()) {
            sweep.rosterExhausted = true;
            if (sweep.tickTask != null) {
                sweep.tickTask.cancel();
                sweep.tickTask = null;
            }
        }
        if (!offlineBatch.isEmpty()) {
            sweep.pendingAsyncBatches++;
            scheduler.runAsync(() -> readOfflineBatchAsync(sweep, offlineBatch));
        } else if (sweep.rosterExhausted && sweep.pendingAsyncBatches == 0) {
            completeSweep(sweep);
        }
    }

    private void readOfflineBatchAsync(ActiveSweep sweep, List<StatsCollector.OfflineMetadata> batch) {
        List<StatsService.RawPlayerRefresh> results = new ArrayList<>(batch.size());
        for (StatsCollector.OfflineMetadata meta : batch) {
            if (sweep.cancelled.get()) {
                return;
            }
            try {
                RawStats raw = OfflineStatsFiles.read(sweep.statsDir, meta.uuid(), sweep.schema.validItems());
                results.add(new StatsService.RawPlayerRefresh(meta.uuid(), meta.name(), meta.firstJoinedAt(),
                        meta.lastSeenAt(), raw, sweep.schema.mapper()));
            } catch (IOException | RuntimeException e) {
                logger.log(Level.WARNING, "stats: could not read statistics of " + meta.uuid(), e);
            }
        }
        if (sweep.cancelled.get()) {
            return;
        }
        scheduler.runOnMain(() -> offlineBatchDone(sweep, results));
    }

    private void offlineBatchDone(ActiveSweep sweep, List<StatsService.RawPlayerRefresh> results) {
        if (sweep.cancelled.get() || activeSweep != sweep) {
            return;
        }
        List<StatsService.RawPlayerRefresh> stillOffline = new ArrayList<>(results.size());
        for (StatsService.RawPlayerRefresh refresh : results) {
            if (server.getPlayer(refresh.uuid()) == null) {
                stillOffline.add(refresh);
            }
        }
        service.rawPlayersRefreshed(stillOffline);
        sweep.pendingAsyncBatches--;
        if (sweep.rosterExhausted && sweep.pendingAsyncBatches == 0) {
            completeSweep(sweep);
        }
    }

    private void completeSweep(ActiveSweep sweep) {
        if (activeSweep == sweep) {
            activeSweep = null;
        }
        finishSweep();
    }

    private void finishSweep() {
        refreshBans();
        if (!sweepReported) {
            sweepReported = true;
            service.sweepFinished();
        }
        Runnable done = freshSweepDone;
        freshSweepDone = null;
        if (done != null) {
            done.run();
        }
    }

    private void refreshOnline() {
        if (stopped || paused) {
            return;
        }
        refreshBans();
        if (onlineTask != null) {
            return;
        }
        List<Player> online = List.copyOf(server.getOnlinePlayers());
        if (online.isEmpty()) {
            return;
        }
        Iterator<Player> roster = online.iterator();
        drainOnlineBatch(roster);
        if (roster.hasNext()) {
            onlineTask = scheduler.runRepeating(TICK, TICK, () -> drainOnlineBatch(roster));
        }
    }

    private void drainOnlineBatch(Iterator<Player> roster) {
        List<StatsService.RawPlayerRefresh> batch = new ArrayList<>();
        long deadline = clock.millis() + TICK_BUDGET_MILLIS;
        int limit = config.batchSize();
        for (int read = 0; read < limit && roster.hasNext(); read++) {
            Player player = roster.next();
            if (!player.isOnline()) {
                continue;
            }
            StatsService.RawPlayerRefresh refresh = readQuietly(player);
            if (refresh != null) {
                batch.add(refresh);
            }
            if (clock.millis() >= deadline) {
                break;
            }
        }
        service.rawPlayersRefreshed(batch);
        if (!roster.hasNext() && onlineTask != null) {
            onlineTask.cancel();
            onlineTask = null;
        }
    }

    private void refreshBans() {
        try {
            service.bannedPlayers(BukkitBanList.read(server));
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "stats: could not read the ban list", e);
        }
    }

    private StatsService.RawPlayerRefresh readQuietly(OfflinePlayer player) {
        try {
            return collector.refresh(player);
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "stats: could not read statistics of " + player.getUniqueId(), e);
            return null;
        }
    }

    private StatsCollector.OfflineMetadata readOfflineMetadataQuietly(OfflinePlayer player) {
        try {
            return collector.offlineMetadata(player);
        } catch (RuntimeException e) {
            logger.log(Level.WARNING, "stats: could not read statistics of " + player.getUniqueId(), e);
            return null;
        }
    }

    private static final class ActiveSweep {
        final Iterator<OfflinePlayer> roster;
        final AtomicBoolean cancelled = new AtomicBoolean();
        boolean initialized;
        Path statsDir;
        BukkitStatReader.OfflineSchema schema;
        Scheduler.Task tickTask;
        boolean rosterExhausted;
        int pendingAsyncBatches;

        ActiveSweep(Iterator<OfflinePlayer> roster) {
            this.roster = roster;
        }

        void cancel() {
            cancelled.set(true);
            if (tickTask != null) {
                tickTask.cancel();
                tickTask = null;
            }
        }
    }
}
