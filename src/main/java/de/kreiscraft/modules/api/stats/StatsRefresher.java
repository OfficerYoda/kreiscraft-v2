package de.kreiscraft.modules.api.stats;

import de.kreiscraft.core.scheduler.Scheduler;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;

/**
 * Keeps stats current without anyone rejoining. Runs on the main thread (Bukkit stat calls need it)
 * and hands plain values to {@link StatsService}.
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
    private Scheduler.Task sweepTask;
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
        if (sweepTask != null) {
            sweepTask.cancel();
            sweepTask = null;
        }
        if (onlineTask != null) {
            onlineTask.cancel();
            onlineTask = null;
        }
    }

    private void startSweep() {
        if (stopped || paused || sweepTask != null) {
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
        sweepTask = scheduler.runRepeating(TICK, TICK, () -> sweepBatch(roster));
    }

    private void sweepBatch(Iterator<OfflinePlayer> roster) {
        List<StatsService.RawPlayerRefresh> batch = new ArrayList<>();
        long deadline = clock.millis() + TICK_BUDGET_MILLIS;
        int limit = config.batchSize();
        for (int read = 0; read < limit && roster.hasNext(); read++) {
            StatsService.RawPlayerRefresh refresh = readQuietly(roster.next());
            if (refresh != null) {
                batch.add(refresh);
            }
            if (clock.millis() >= deadline) {
                break;
            }
        }
        service.rawPlayersRefreshed(batch);
        if (!roster.hasNext()) {
            sweepTask.cancel();
            sweepTask = null;
            finishSweep();
        }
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
}
