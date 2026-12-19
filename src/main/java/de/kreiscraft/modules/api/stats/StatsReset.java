package de.kreiscraft.modules.api.stats;

import de.kreiscraft.core.scheduler.Scheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;

/**
 * Resets every player's statistics, online and offline, so the zeros survive the next refresh, and
 * clears the activity feed and every advancement. Everything starts and finishes on the main thread.
 *
 * <ol>
 *   <li>Block joins, take the stats snapshot away (endpoints answer 503), pause the refresh and the
 *       collector, and write a timestamped copy of {@code stats.db}. A failed backup aborts the
 *       reset before anything is changed.
 *   <li>Zero every online player's vanilla statistics and revoke their advancements,
 *       {@code batchSize} players per tick.
 *   <li>Rewrite the vanilla statistics file and delete the advancement file of every other player
 *       off the main thread.
 *   <li>Clear the cached statistics, {@code bred} counts and activity feed in the database; players
 *       stay.
 *   <li>Resume the collector and run a fresh full sweep. Joins are allowed again before it ends,
 *       but another reset is refused until it has.
 * </ol>
 */
final class StatsReset {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneOffset.UTC);

    /**
     * What a reset did.
     *
     * @param backup the database copy written first, or {@code null} if it could not be written
     * @param reset players whose vanilla statistics were zeroed
     * @param failed names of players that could not be reset
     * @param error {@code null} on success, otherwise why the reset could not run or finish
     */
    record Report(Path backup, int reset, List<String> failed, String error) {
    }

    private enum Phase {
        IDLE, WIPING, SWEEPING
    }

    private final Server server;
    private final Scheduler scheduler;
    private final StatsService service;
    private final StatsRefresher refresher;
    private final StatsCollector collector;
    private final Consumer<Player> wiper;
    private final Supplier<Path> statsDirectory;
    private final Supplier<Path> advancementsDirectory;
    private final IntSupplier dataVersion;
    private final Path dataFolder;
    private final Clock clock;
    private final int batchSize;
    private final Logger logger;
    private volatile Phase phase = Phase.IDLE;
    private Scheduler.Task wipeTask;

    StatsReset(Server server, Scheduler scheduler, StatsService service, StatsRefresher refresher,
            StatsCollector collector, Consumer<Player> wiper, Supplier<Path> statsDirectory,
            Supplier<Path> advancementsDirectory, IntSupplier dataVersion,
            Path dataFolder, Clock clock, int batchSize, Logger logger) {
        this.server = server;
        this.scheduler = scheduler;
        this.service = service;
        this.refresher = refresher;
        this.collector = collector;
        this.wiper = wiper;
        this.statsDirectory = statsDirectory;
        this.advancementsDirectory = advancementsDirectory;
        this.dataVersion = dataVersion;
        this.dataFolder = dataFolder;
        this.clock = clock;
        this.batchSize = batchSize;
        this.logger = logger;
    }

    /** True from the start of a reset until its fresh sweep has ended. */
    boolean isRunning() {
        return phase != Phase.IDLE;
    }

    /** True while the data is being wiped; safe to read from any thread. */
    boolean joinsBlocked() {
        return phase == Phase.WIPING;
    }

    /**
     * Starts a reset. Returns {@code false}, doing nothing, if one is already running.
     *
     * @param done receives the report on the main thread once the data is wiped (the fresh sweep
     *     may still be running) or the reset was aborted
     */
    boolean start(Consumer<Report> done) {
        synchronized (this) {
            if (phase != Phase.IDLE) {
                return false;
            }
            phase = Phase.WIPING;
        }
        Run run = new Run(done);
        try {
            run.begin();
        } catch (RuntimeException e) {
            run.abort("could not start: " + e);
        }
        return true;
    }

    /** Stops a reset in progress at the next step, for shutdown. Nothing is rolled back. */
    void cancel() {
        Scheduler.Task task = wipeTask;
        if (task != null) {
            task.cancel();
        }
        phase = Phase.IDLE;
    }

    private final class Run {

        private final Consumer<Report> done;
        private final List<String> failed = new ArrayList<>();
        private Path backup;
        private int reset;

        Run(Consumer<Report> done) {
            this.done = done;
        }

        void begin() {
            service.suspendPublishing();
            refresher.pause();
            collector.pause();
            Path target = backupFile();
            service.backupTo(target).whenComplete((ignored, error) -> scheduler.runOnMain(() -> {
                if (error != null) {
                    logger.log(Level.SEVERE, "stats reset: backup failed, nothing was reset", error);
                    abort("backup failed: " + error.getMessage());
                    return;
                }
                backup = target;
                logger.info("stats reset: wrote backup " + target.getFileName());
                wipeOnline();
            }));
        }

        /** {@code stats-backup-<stamp>.db}, with a {@code -2}, {@code -3}... suffix if that file exists. */
        private Path backupFile() {
            String base = "stats-backup-" + STAMP.format(clock.instant());
            Path file = dataFolder.resolve(base + ".db");
            for (int n = 2; Files.exists(file); n++) {
                file = dataFolder.resolve(base + "-" + n + ".db");
            }
            return file;
        }

        private void wipeOnline() {
            ArrayDeque<Player> queue = new ArrayDeque<>(server.getOnlinePlayers());
            wipeTask = scheduler.runRepeating(StatsRefresher.TICK, StatsRefresher.TICK, () -> {
                long deadline = clock.millis() + StatsRefresher.TICK_BUDGET_MILLIS;
                for (int i = 0; i < batchSize && !queue.isEmpty(); i++) {
                    wipe(queue.pollFirst());
                    if (clock.millis() >= deadline) {
                        break;
                    }
                }
                if (queue.isEmpty()) {
                    wipeTask.cancel();
                    wipeTask = null;
                    wipeOffline();
                }
            });
        }

        private void wipe(Player player) {
            if (!player.isOnline()) {
                return;
            }
            try {
                wiper.accept(player);
                reset++;
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "stats reset: could not reset " + player.getName(), e);
                failed.add(player.getName());
            }
        }

        private void wipeOffline() {
            Set<UUID> online = new HashSet<>();
            for (Player player : server.getOnlinePlayers()) {
                online.add(player.getUniqueId());
            }
            int version = dataVersion.getAsInt();
            Path directory = statsDirectory.get();
            Path advancements = advancementsDirectory.get();
            scheduler.runAsync(() -> {
                OfflineStatsFiles.Result result = null;
                RuntimeException error = null;
                try {
                    OfflineStatsFiles.Result stats = OfflineStatsFiles.rewriteEmpty(directory, online, version);
                    OfflineStatsFiles.Result removed = OfflineAdvancementFiles.deleteAll(advancements, online);
                    Set<UUID> failedPlayers = new LinkedHashSet<>(stats.failed());
                    failedPlayers.addAll(removed.failed());
                    result = new OfflineStatsFiles.Result(stats.rewritten(), List.copyOf(failedPlayers));
                } catch (RuntimeException e) {
                    error = e;
                }
                OfflineStatsFiles.Result files = result;
                RuntimeException failure = error;
                scheduler.runOnMain(() -> filesDone(files, failure));
            });
        }

        private void filesDone(OfflineStatsFiles.Result files, RuntimeException failure) {
            String error = null;
            if (failure != null) {
                logger.log(Level.SEVERE, "stats reset: could not rewrite the statistics or advancement files", failure);
                error = "could not rewrite the statistics or advancement files: " + failure.getMessage();
            } else {
                reset += files.rewritten();
                for (UUID uuid : files.failed()) {
                    OfflinePlayer player = server.getOfflinePlayer(uuid);
                    String name = player.getName() == null ? uuid.toString() : player.getName();
                    logger.warning("stats reset: could not reset the statistics or advancement file of " + name);
                    failed.add(name);
                }
            }
            String fileError = error;
            service.clearAll().whenComplete((ignored, dbError) -> scheduler.runOnMain(() -> {
                String message = fileError;
                if (dbError != null) {
                    logger.log(Level.SEVERE, "stats reset: could not clear the stats database", dbError);
                    message = (message == null ? "" : message + "; ") + "could not clear the stats database: "
                            + dbError.getMessage();
                }
                finish(message);
            }));
        }

        private void finish(String error) {
            Report report = new Report(backup, reset, List.copyOf(failed), error);
            logger.info("stats reset: reset " + reset + " players, " + failed.size() + " failed"
                    + (error == null ? "" : " (" + error + ")"));
            resumeAndSweep();
            done.accept(report);
        }

        void abort(String error) {
            resumeAndSweep();
            done.accept(new Report(backup, 0, List.of(), error));
        }

        private void resumeAndSweep() {
            collector.resume();
            phase = Phase.SWEEPING;
            refresher.startFreshSweep(() -> phase = Phase.IDLE);
        }
    }
}
