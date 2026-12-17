package de.kreiscraft.modules.api.stats;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Revokes the advancements of offline players by deleting their per-player advancement files
 * ({@code <uuid>.json}); a missing file is a player with no advancements. Pure file work with no
 * Bukkit; call off the main thread.
 */
final class OfflineAdvancementFiles {

    private static final Pattern FILE_NAME = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.json");

    private OfflineAdvancementFiles() {}

    /**
     * Finds the advancements folder: {@code players/advancements} (Minecraft 26.1 and later) or the
     * older {@code advancements}, in the first of {@code worldFolders} that has one. If none exists,
     * the new location in the first folder is returned and the deletion finds nothing to do.
     */
    static Path locate(List<Path> worldFolders) {
        for (Path world : worldFolders) {
            for (Path candidate : List.of(world.resolve("players").resolve("advancements"),
                    world.resolve("advancements"))) {
                if (Files.isDirectory(candidate)) {
                    return candidate;
                }
            }
        }
        return worldFolders.get(0).resolve("players").resolve("advancements");
    }

    /**
     * Deletes every player file in {@code directory} except those of {@code skip}. A missing
     * directory is nothing to do.
     *
     * @return the number of files deleted and the players whose file could not be deleted
     */
    static OfflineStatsFiles.Result deleteAll(Path directory, Set<UUID> skip) {
        List<UUID> failed = new ArrayList<>();
        int deleted = 0;
        if (!Files.isDirectory(directory)) {
            return new OfflineStatsFiles.Result(0, failed);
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
                    Files.delete(file);
                    deleted++;
                } catch (IOException | RuntimeException e) {
                    failed.add(uuid);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed to list " + directory, e);
        }
        return new OfflineStatsFiles.Result(deleted, failed);
    }
}
