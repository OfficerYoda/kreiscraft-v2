package de.kreiscraft.core.config;

import de.kreiscraft.core.scheduler.Scheduler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AutoSaveTask {

    private static final Logger LOGGER = Logger.getLogger(AutoSaveTask.class.getName());

    private final Scheduler scheduler;
    private final Duration interval;
    private final Supplier<List<DataFile<?>>> filesProvider;
    private Scheduler.Task task;

    public AutoSaveTask(Scheduler scheduler, Duration interval,
            Supplier<List<DataFile<?>>> filesProvider) {
        this.scheduler = scheduler;
        this.interval = interval;
        this.filesProvider = filesProvider;
    }

    public void start() {
        task = scheduler.runRepeating(interval, interval, this::flushAllAsync);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
        }
        flushAllSync();
    }

    private void flushAllAsync() {
        List<PendingWrite> pending = new ArrayList<>();
        for (DataFile<?> file : filesProvider.get()) {
            try {
                DataFile.Snapshot snapshot = file.snapshotIfDirty();
                if (snapshot != null) {
                    pending.add(new PendingWrite(file, snapshot));
                }
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "auto-save failed for " + file.relativePath(), e);
            }
        }
        if (pending.isEmpty()) {
            return;
        }
        scheduler.runAsync(() -> {
            for (PendingWrite write : pending) {
                try {
                    write.file().writeSnapshot(write.snapshot());
                } catch (Exception e) {
                    LOGGER.log(Level.WARNING, "auto-save failed for " + write.file().relativePath(), e);
                }
            }
        });
    }

    private void flushAllSync() {
        for (DataFile<?> f : filesProvider.get()) {
            try {
                f.flushIfDirty();
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "auto-save failed for " + f.relativePath(), e);
            }
        }
    }

    private record PendingWrite(DataFile<?> file, DataFile.Snapshot snapshot) {
    }
}
