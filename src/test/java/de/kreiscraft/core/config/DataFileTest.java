package de.kreiscraft.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.testsupport.MockScheduler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.serialize.SerializationException;

class DataFileTest {

    static final class CounterData extends DataFile<Map<String, Integer>> {
        CounterData(Path folder) {
            super(folder, "counters.yml");
        }

        @Override
        protected Map<String, Integer> load(ConfigurationNode node) throws SerializationException {
            Map<String, Integer> m = new LinkedHashMap<>();
            node.childrenMap().forEach((k, v) -> m.put(String.valueOf(k), v.getInt(0)));
            return m;
        }

        @Override
        protected void save(Map<String, Integer> state, ConfigurationNode node) throws SerializationException {
            node.set(null);
            for (var e : state.entrySet()) {
                node.node(e.getKey()).set(e.getValue());
            }
        }

        @Override
        protected Map<String, Integer> empty() {
            return new LinkedHashMap<>();
        }
    }

    @Test
    void update_thenFlush_writesToDisk(@TempDir Path tmp) throws IOException {
        CounterData data = new CounterData(tmp);
        data.load();
        data.update(m -> m.put("apples", 3));
        data.flushIfDirty();
        assertThat(Files.readString(tmp.resolve("counters.yml"))).contains("apples: 3");
    }

    @Test
    void flush_isNoop_whenClean(@TempDir Path tmp) throws IOException {
        CounterData data = new CounterData(tmp);
        data.load();
        data.flushIfDirty();
        assertThat(Files.exists(tmp.resolve("counters.yml"))).isFalse();
    }

    @Test
    void autoSaveTask_flushesDirtyFiles(@TempDir Path tmp) throws IOException {
        CounterData data = new CounterData(tmp);
        data.load();
        data.update(m -> m.put("bananas", 7));

        MockScheduler sched = new MockScheduler();
        AutoSaveTask task = new AutoSaveTask(sched, Duration.ofMinutes(5),
                () -> java.util.List.of(data));
        task.start();
        sched.advance(Duration.ofMinutes(5));

        assertThat(Files.readString(tmp.resolve("counters.yml"))).contains("bananas: 7");
    }

    @Test
    void autoSaveTask_offloadsWritesAsyncAndPreventsStaleOverwriteOnStop(@TempDir Path tmp)
            throws IOException {
        CounterData data = new CounterData(tmp);
        data.load();
        data.update(m -> m.put("bananas", 7));

        Queue<Runnable> asyncQueue = new ArrayDeque<>();
        MockScheduler delegate = new MockScheduler();
        Scheduler deferredAsync = new Scheduler() {
            @Override
            public Task runOnMain(Runnable task) {
                return delegate.runOnMain(task);
            }

            @Override
            public Task runAsync(Runnable task) {
                asyncQueue.add(task);
                return new Task() {
                    @Override
                    public void cancel() {}

                    @Override
                    public boolean isCancelled() {
                        return false;
                    }
                };
            }

            @Override
            public Task runLater(Duration delay, Runnable task) {
                return delegate.runLater(delay, task);
            }

            @Override
            public Task runRepeating(Duration delay, Duration period, Runnable task) {
                return delegate.runRepeating(delay, period, task);
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        };

        AutoSaveTask task = new AutoSaveTask(deferredAsync, Duration.ofMinutes(5), () -> List.of(data));
        task.start();
        delegate.advance(Duration.ofMinutes(5));

        assertThat(asyncQueue).hasSize(1);
        assertThat(Files.exists(tmp.resolve("counters.yml"))).isFalse();

        // Update state and stop before the queued async write runs: stop must flush synchronously.
        data.update(m -> m.put("bananas", 99));
        task.stop();
        assertThat(Files.readString(tmp.resolve("counters.yml"))).contains("bananas: 99");

        // Running the stale async task afterwards must NOT overwrite the newer value.
        asyncQueue.poll().run();
        assertThat(Files.readString(tmp.resolve("counters.yml"))).contains("bananas: 99");
    }

    @Test
    void autoSaveTask_retriesDirtyFileAfterFailedWrite(@TempDir Path tmp) throws IOException {
        AtomicBoolean failNextWrite = new AtomicBoolean(true);
        DataFile<Map<String, Integer>> data = new DataFile<>(tmp, "flaky.yml") {
            @Override
            protected Map<String, Integer> load(ConfigurationNode node) {
                return new LinkedHashMap<>();
            }

            @Override
            protected void save(Map<String, Integer> state, ConfigurationNode node)
                    throws SerializationException {
                node.set(null);
                for (var e : state.entrySet()) {
                    node.node(e.getKey()).set(e.getValue());
                }
            }

            @Override
            protected Map<String, Integer> empty() {
                return new LinkedHashMap<>();
            }

            @Override
            protected void write(ConfigurationNode node) throws IOException {
                if (failNextWrite.compareAndSet(true, false)) {
                    throw new IOException("simulated disk error");
                }
                super.write(node);
            }
        };
        data.load();
        data.update(m -> m.put("pears", 4));

        MockScheduler sched = new MockScheduler();
        AutoSaveTask task = new AutoSaveTask(sched, Duration.ofMinutes(5), () -> List.of(data));
        task.start();

        sched.advance(Duration.ofMinutes(5));
        assertThat(Files.exists(tmp.resolve("flaky.yml"))).isFalse();

        sched.advance(Duration.ofMinutes(5));
        assertThat(Files.readString(tmp.resolve("flaky.yml"))).contains("pears: 4");
    }
}
