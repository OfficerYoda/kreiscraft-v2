package de.kreiscraft.core.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.representer.Representer;

/**
 * Adds keys that a bundled YAML resource defines but the server's copy lacks, so a plugin update
 * that introduces new configuration or language entries writes them to disk.
 *
 * <p>Only missing mapping keys are added; existing values, including nulls, lists and keys the
 * bundled resource no longer knows, are left untouched. The merge works on SnakeYAML nodes, so the
 * server file keeps its comments and scalar styles, and added keys carry their bundled comments.
 * The file is rewritten only when something was added.
 */
public final class BundledDefaults {

    private BundledDefaults() {}

    /**
     * Adds every key of the bundled {@code resource} that is missing from {@code file}.
     *
     * @return the dotted paths of the added keys, in bundled order; empty when nothing changed, the
     *     file does not exist or the resource is not bundled
     */
    public static List<String> addMissing(Path file, ClassLoader jarLoader, String resource)
            throws IOException {
        return addMissing(file, jarLoader, resource, ConfigFileReplacer.ATOMIC_WHEN_SUPPORTED);
    }

    static List<String> addMissing(
            Path file, ClassLoader jarLoader, String resource, ConfigFileReplacer replacer)
            throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        Yaml yaml = yaml();
        Node bundled;
        try (InputStream in = jarLoader.getResourceAsStream(resource)) {
            if (in == null) {
                return List.of();
            }
            bundled = compose(yaml, new InputStreamReader(in, StandardCharsets.UTF_8), resource);
        }
        Node live = compose(yaml, Files.newBufferedReader(file, StandardCharsets.UTF_8), file.toString());
        if (!(bundled instanceof MappingNode bundledMap)) {
            return List.of();
        }
        if (live == null) {
            live = new MappingNode(bundledMap.getTag(), new ArrayList<>(), bundledMap.getFlowStyle());
        }
        if (!(live instanceof MappingNode liveMap)) {
            return List.of();
        }
        List<String> added = new ArrayList<>();
        merge(bundledMap, liveMap, "", added);
        if (!added.isEmpty()) {
            write(file, yaml, liveMap, replacer);
        }
        return List.copyOf(added);
    }

    /**
     * Copies missing tuples from {@code from} into {@code into}. Each added key is placed after the
     * nearest preceding bundled sibling that the live file already has, keeping the bundled order.
     */
    private static void merge(MappingNode from, MappingNode into, String prefix, List<String> added) {
        List<NodeTuple> target = new ArrayList<>(into.getValue());
        int insertAt = 0;
        boolean changed = false;
        for (NodeTuple tuple : from.getValue()) {
            String key = keyOf(tuple);
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            int existing = indexOf(target, key);
            if (existing < 0) {
                target.add(insertAt++, tuple);
                added.add(path);
                changed = true;
                continue;
            }
            insertAt = existing + 1;
            if (tuple.getValueNode() instanceof MappingNode fromChild
                    && target.get(existing).getValueNode() instanceof MappingNode intoChild) {
                merge(fromChild, intoChild, path, added);
            }
        }
        if (changed) {
            into.setValue(target);
        }
    }

    private static int indexOf(List<NodeTuple> tuples, String key) {
        for (int i = 0; i < tuples.size(); i++) {
            if (Objects.equals(keyOf(tuples.get(i)), key)) {
                return i;
            }
        }
        return -1;
    }

    private static String keyOf(NodeTuple tuple) {
        return tuple.getKeyNode() instanceof ScalarNode scalar ? scalar.getValue() : null;
    }

    private static Node compose(Yaml yaml, Reader reader, String source) throws IOException {
        try (reader) {
            return yaml.compose(reader);
        } catch (YAMLException e) {
            throw new IOException("failed to parse " + source + ": " + e.getMessage(), e);
        }
    }

    /** Writes the merged tree to a flushed temporary file and replaces the live file with it. */
    private static void write(Path file, Yaml yaml, Node root, ConfigFileReplacer replacer)
            throws IOException {
        StringWriter out = new StringWriter();
        yaml.serialize(root, out);
        Path directory = file.toAbsolutePath().getParent();
        Path temp = Files.createTempFile(directory, file.getFileName() + "-", ".tmp");
        boolean replaced = false;
        try {
            try {
                Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(file));
            } catch (UnsupportedOperationException | IOException ignored) {
                // Non-POSIX filesystem or unreadable source: keep the temporary file's defaults.
            }
            try (FileChannel channel =
                    FileChannel.open(temp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(out.toString());
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            replacer.replace(temp, file);
            replaced = true;
        } finally {
            if (!replaced) {
                Files.deleteIfExists(temp);
            }
        }
    }

    private static Yaml yaml() {
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setProcessComments(true);
        DumperOptions dumperOptions = new DumperOptions();
        dumperOptions.setProcessComments(true);
        dumperOptions.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        dumperOptions.setIndent(2);
        dumperOptions.setIndicatorIndent(2);
        dumperOptions.setIndentWithIndicator(true);
        dumperOptions.setSplitLines(false);
        dumperOptions.setWidth(Integer.MAX_VALUE);
        return new Yaml(
                new SafeConstructor(loaderOptions),
                new Representer(dumperOptions),
                dumperOptions,
                loaderOptions);
    }
}
