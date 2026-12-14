package de.kreiscraft.modules.api.stats;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The ordered migrations the code knows; the last version is the schema the code expects. */
public final class MigrationSet {

    private static final String DIRECTORY = "stats/migrations/";

    private final List<Migration> migrations;

    private MigrationSet(List<Migration> migrations) {
        this.migrations = List.copyOf(migrations);
    }

    /** Reads {@code stats/migrations/index.txt} and the numbered files it lists from the plugin jar. */
    public static MigrationSet bundled() {
        List<Migration> loaded = new ArrayList<>();
        for (String line : readResource("index.txt").split("\n")) {
            String fileName = line.strip();
            if (fileName.isEmpty() || fileName.startsWith("#")) {
                continue;
            }
            int dash = fileName.indexOf('-');
            if (dash < 1 || !fileName.endsWith(".sql")) {
                throw new IllegalStateException("bad migration file name: " + fileName);
            }
            int version = Integer.parseInt(fileName.substring(0, dash));
            String name = fileName.substring(dash + 1, fileName.length() - ".sql".length());
            loaded.add(new Migration(version, name, readResource(fileName)));
        }
        return of(loaded);
    }

    public static MigrationSet of(List<Migration> migrations) {
        for (int i = 0; i < migrations.size(); i++) {
            if (migrations.get(i).version() != i + 1) {
                throw new IllegalArgumentException("migrations must be numbered 1..n without gaps");
            }
        }
        return new MigrationSet(migrations);
    }

    /** A copy with one more migration appended (used by tests to simulate a later release). */
    public MigrationSet with(Migration next) {
        List<Migration> all = new ArrayList<>(migrations);
        all.add(next);
        return of(all);
    }

    public List<Migration> migrations() {
        return migrations;
    }

    public int latestVersion() {
        return migrations.size();
    }

    /** The migrations that bring a file at {@code version} up to date, in order. */
    List<Migration> after(int version) {
        return migrations.subList(Math.min(version, migrations.size()), migrations.size());
    }

    private static String readResource(String fileName) {
        String path = DIRECTORY + fileName;
        try (InputStream in = MigrationSet.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing migration resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
