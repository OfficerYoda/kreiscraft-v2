package de.kreiscraft.modules.api.stats;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.regex.Pattern;

/**
 * Empties vanilla per-player statistics files ({@code <uuid>.json}) in one pass, which is far
 * cheaper than {@code OfflinePlayer#setStatistic} per statistic (every call rewrites the file).
 * Pure file work with no Bukkit; call off the main thread.
 */
final class OfflineStatsFiles {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern FILE_NAME = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.json");

    private OfflineStatsFiles() {}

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
