package de.kreiscraft.modules.api.stats;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import org.bukkit.Server;
import org.bukkit.World;

/**
 * Reads and resets vanilla per-player statistics files ({@code <uuid>.json}) in one pass, which is
 * far cheaper than {@code OfflinePlayer#getStatistic} or {@code setStatistic} per statistic (every
 * call re-parses or rewrites the whole file on Paper). Pure file work with no Bukkit; call off the
 * main thread.
 */
final class OfflineStatsFiles {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FILE_NAME = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.json");

    private OfflineStatsFiles() {}

    /**
     * Candidate main-world folders for {@code server}, in preference order. Returns an empty list
     * when {@code server} has neither loaded worlds nor a world container (e.g. a mock in tests).
     */
    static List<Path> worldFolders(Server server) {
        List<Path> candidates = new ArrayList<>();
        List<World> worlds = server.getWorlds();
        File container = server.getWorldContainer();
        if (worlds != null && !worlds.isEmpty()) {
            World main = worlds.get(0);
            if (main.getWorldFolder() != null) {
                candidates.add(main.getWorldFolder().toPath());
            }
            if (container != null && main.getName() != null) {
                candidates.add(container.toPath().resolve(main.getName()));
            }
        } else if (container != null) {
            candidates.add(container.toPath().resolve("world"));
        }
        return candidates;
    }

    /**
     * Returns the existing vanilla statistics directory for {@code server}, or {@code null} if none
     * exists on disk.
     */
    static Path locateExisting(Server server) {
        List<Path> folders = worldFolders(server);
        if (folders.isEmpty()) {
            return null;
        }
        Path candidate = locate(folders);
        return Files.isDirectory(candidate) ? candidate : null;
    }

    /**
     * Finds the statistics folder: {@code players/stats} (Minecraft 26.1 and later) or the older
     * {@code stats}, in the first of {@code worldFolders} that has one. If none exists, the new
     * location in the first folder is returned and the rewrite finds nothing to do.
     */
    static Path locate(List<Path> worldFolders) {
        for (Path world : worldFolders) {
            for (Path candidate : List.of(world.resolve("players").resolve("stats"), world.resolve("stats"))) {
                if (Files.isDirectory(candidate)) {
                    return candidate;
                }
            }
        }
        return worldFolders.get(0).resolve("players").resolve("stats");
    }

    /**
     * Reads one offline player's vanilla statistics JSON file into {@link RawStats} in a single
     * pass. A missing file yields an empty {@link RawStats}, matching vanilla's
     * {@code ServerStatsCounter}. Call off the main thread.
     *
     * @param validItems if non-null, filters {@code minecraft:crafted} and
     *     {@code minecraft:picked_up} to known item ids so results match {@link BukkitStatReader}
     */
    static RawStats read(Path directory, UUID uuid, Set<String> validItems) throws IOException {
        Path file = directory.resolve(uuid + ".json");
        if (!Files.isRegularFile(file)) {
            return RawStats.builder().build();
        }
        JsonNode root = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
        if (root == null || !root.isObject()) {
            throw new IOException("expected JSON object in " + file);
        }
        JsonNode stats = root.get("stats");
        if (stats == null || stats.isNull() || stats.isMissingNode()) {
            return RawStats.builder().build();
        }
        if (!stats.isObject()) {
            throw new IOException("expected 'stats' JSON object in " + file);
        }

        RawStats.Builder raw = RawStats.builder();
        readCategory(stats.get("minecraft:custom"), (key, value) -> {
            VanillaStat stat = VanillaStat.fromJsonKey(key);
            if (stat != null) {
                raw.count(stat, value);
            }
        });
        readCategory(stats.get("minecraft:mined"), raw::mined);
        readCategory(stats.get("minecraft:used"), raw::used);
        readCategory(stats.get("minecraft:crafted"), (id, value) -> {
            if (validItems == null || validItems.contains(id)) {
                raw.crafted(id, value);
            }
        });
        readCategory(stats.get("minecraft:picked_up"), (id, value) -> {
            if (validItems == null || validItems.contains(id)) {
                raw.pickedUp(id, value);
            }
        });
        readCategory(stats.get("minecraft:killed"), raw::killed);
        return raw.build();
    }

    private static void readCategory(JsonNode category, BiConsumer<String, Long> consumer) {
        if (category == null || !category.isObject()) {
            return;
        }
        category.fields().forEachRemaining(entry -> {
            JsonNode value = entry.getValue();
            if (value != null && value.isNumber()) {
                consumer.accept(entry.getKey(), value.asLong());
            }
        });
    }

    /**
     * @param rewritten files replaced by an empty statistics document
     * @param failed players whose file could not be replaced; it is left as it was
     */
    record Result(int rewritten, List<UUID> failed) {
    }

    /**
     * Replaces every player file in {@code directory} except those of {@code skip} with
     * {@code {"stats":{},"DataVersion":N}}. {@code N} is the file's own {@code DataVersion} so the
     * server upgrades it like any other file; a file without a usable one gets
     * {@code currentDataVersion}. A missing directory is nothing to do.
     */
    static Result rewriteEmpty(Path directory, Set<UUID> skip, int currentDataVersion) {
        List<UUID> failed = new ArrayList<>();
        int rewritten = 0;
        if (!Files.isDirectory(directory)) {
            return new Result(0, failed);
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (!FILE_NAME.matcher(name).matches()) {
                    continue;
                }
                UUID uuid = UUID.fromString(name.substring(0, name.length() - ".json".length()));
                if (skip.contains(uuid)) {
                    continue;
                }
                try {
                    replace(file, dataVersion(file, currentDataVersion));
                    rewritten++;
                } catch (IOException | RuntimeException e) {
                    failed.add(uuid);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list " + directory, e);
        }
        return new Result(rewritten, failed);
    }

    private static int dataVersion(Path file, int fallback) {
        try {
            JsonNode version = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8)).path("DataVersion");
            return version.isInt() && version.asInt() > 0 ? version.asInt() : fallback;
        } catch (IOException | RuntimeException e) {
            return fallback;
        }
    }

    private static void replace(Path file, int dataVersion) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Map<String, Object> document = new LinkedHashMap<>();
            document.put("stats", Map.of());
            document.put("DataVersion", dataVersion);
            Files.writeString(temp, JSON.writeValueAsString(document), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
