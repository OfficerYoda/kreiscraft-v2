package de.kreiscraft.core.config;

import de.kreiscraft.core.config.serializers.KreiscraftSerializers;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.ConfigurationOptions;
import org.spongepowered.configurate.loader.ParsingException;
import org.spongepowered.configurate.serialize.SerializationException;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

public abstract class DataFile<T> {

    private final Path file;
    private final String relativePath;
    private final YamlConfigurationLoader loader;
    private final Object writeLock = new Object();
    private final AtomicLong snapshotSequence = new AtomicLong();
    private volatile long lastWrittenSequence = 0L;
    private T state;
    private volatile boolean dirty;

    protected DataFile(Path dataFolder, String relativePath) {
        this.relativePath = relativePath;
        this.file = dataFolder.resolve(relativePath);
        this.loader = YamlConfigurationLoader.builder()
                .path(file)
                .defaultOptions(ConfigurationOptions.defaults()
                        .serializers(KreiscraftSerializers.builder().build()))
                .build();
    }

    public final String relativePath() {
        return relativePath;
    }

    public final void load() throws IOException {
        if (Files.exists(file)) {
            try {
                this.state = load(loader.load());
            } catch (SerializationException e) {
                throw new IOException("failed to load " + relativePath, e);
            } catch (ParsingException e) {
                this.state = onUnreadable(e);
            }
        } else {
            this.state = empty();
        }
        this.dirty = false;
    }

    /**
     * Called when an existing file cannot be parsed. The default rethrows so genuine corruption is
     * surfaced; a subclass may instead return a safe fallback state.
     */
    protected T onUnreadable(IOException failure) throws IOException {
        throw failure;
    }

    public final T get() {
        return state;
    }

    public final void update(Consumer<T> mutator) {
        mutator.accept(state);
        dirty = true;
    }

    public final void flushIfDirty() throws IOException {
        if (!dirty && lastWrittenSequence >= snapshotSequence.get()) {
            return;
        }
        synchronized (writeLock) {
            if (!dirty && lastWrittenSequence >= snapshotSequence.get()) {
                return;
            }
            dirty = false;
            try {
                ConfigurationNode node = serializeState();
                long sequence = snapshotSequence.incrementAndGet();
                Files.createDirectories(file.getParent());
                write(node);
                lastWrittenSequence = sequence;
            } catch (IOException | RuntimeException e) {
                dirty = true;
                throw e;
            }
        }
    }

    final Snapshot snapshotIfDirty() throws IOException {
        if (!dirty) {
            return null;
        }
        dirty = false;
        try {
            ConfigurationNode node = serializeState();
            return new Snapshot(node, snapshotSequence.incrementAndGet());
        } catch (IOException | RuntimeException e) {
            dirty = true;
            throw e;
        }
    }

    final void writeSnapshot(Snapshot snapshot) throws IOException {
        synchronized (writeLock) {
            if (snapshot.sequence() <= lastWrittenSequence) {
                return;
            }
            try {
                Files.createDirectories(file.getParent());
                write(snapshot.node());
                lastWrittenSequence = snapshot.sequence();
            } catch (IOException | RuntimeException e) {
                dirty = true;
                throw e;
            }
        }
    }

    private ConfigurationNode serializeState() throws IOException {
        ConfigurationNode node = loader.createNode();
        try {
            save(state, node);
            return node;
        } catch (SerializationException e) {
            throw new IOException("failed to save " + relativePath, e);
        }
    }

    record Snapshot(ConfigurationNode node, long sequence) {
    }

    protected abstract T load(ConfigurationNode node) throws SerializationException;

    /** Override when Activity Data needs stronger durability than the default loader provides. */
    protected void write(ConfigurationNode node) throws IOException {
        loader.save(node);
    }

    protected abstract void save(T state, ConfigurationNode node) throws SerializationException;

    protected abstract T empty();
}
