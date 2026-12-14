package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsStoreMigrationTest {

    @TempDir
    Path dir;

    @Test
    void freshFileEndsAtLatestUserVersion() throws Exception {
        Path file = dir.resolve("stats.db");

        try (StatsStore store = StatsStore.open(file, MigrationSet.bundled())) {
            assertThat(store.userVersion()).isEqualTo(MigrationSet.bundled().latestVersion());
        }

        assertThat(userVersion(file)).isEqualTo(MigrationSet.bundled().latestVersion());
        assertThat(tables(file)).contains("player", "stat", "distance_mode", "tally", "event");
        assertThat(dir.resolve("stats.db.v0.bak")).doesNotExist();
    }

    @Test
    void fileOneVersionBehindIsMigratedAndBackedUp() throws Exception {
        Path file = dir.resolve("stats.db");
        MigrationSet bundled = MigrationSet.bundled();
        StatsStore.open(file, bundled).close();
        int old = bundled.latestVersion();
        MigrationSet later = bundled.with(new Migration(old + 1, "later", "ALTER TABLE player ADD COLUMN note TEXT;"));

        try (StatsStore store = StatsStore.open(file, later)) {
            assertThat(store.userVersion()).isEqualTo(old + 1);
        }

        assertThat(userVersion(file)).isEqualTo(old + 1);
        Path backup = dir.resolve("stats.db.v" + old + ".bak");
        assertThat(backup).exists();
        assertThat(userVersion(backup)).isEqualTo(old);
        assertThat(columns(backup, "player")).doesNotContain("note");
        assertThat(columns(file, "player")).contains("note");
    }

    @Test
    void onlyTheLatestBackupIsKept() throws Exception {
        Path file = dir.resolve("stats.db");
        MigrationSet bundled = MigrationSet.bundled();
        StatsStore.open(file, bundled).close();
        int v = bundled.latestVersion();
        MigrationSet second = bundled.with(new Migration(v + 1, "a", "ALTER TABLE player ADD COLUMN a TEXT;"));
        MigrationSet third = second.with(new Migration(v + 2, "b", "ALTER TABLE player ADD COLUMN b TEXT;"));
        StatsStore.open(file, second).close();

        StatsStore.open(file, third).close();

        assertThat(dir.resolve("stats.db.v" + v + ".bak")).doesNotExist();
        assertThat(dir.resolve("stats.db.v" + (v + 1) + ".bak")).exists();
    }

    @Test
    void severalVersionsBehindCatchUpInOneStart() throws Exception {
        Path file = dir.resolve("stats.db");
        MigrationSet bundled = MigrationSet.bundled();
        StatsStore.open(file, bundled).close();
        int v = bundled.latestVersion();
        MigrationSet later = bundled
                .with(new Migration(v + 1, "a", "ALTER TABLE player ADD COLUMN a TEXT;"))
                .with(new Migration(v + 2, "b", "ALTER TABLE player ADD COLUMN b TEXT;"));

        try (StatsStore store = StatsStore.open(file, later)) {
            assertThat(store.userVersion()).isEqualTo(v + 2);
        }

        assertThat(dir.resolve("stats.db.v" + v + ".bak")).exists();
    }

    @Test
    void newerFileIsRejectedAndLeftUntouched() throws Exception {
        Path file = dir.resolve("stats.db");
        StatsStore.open(file, MigrationSet.bundled()).close();
        int v = MigrationSet.bundled().latestVersion();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            c.createStatement().execute("PRAGMA user_version = " + (v + 5));
        }
        byte[] before = Files.readAllBytes(file);

        assertThatThrownBy(() -> StatsStore.open(file, MigrationSet.bundled()))
                .isInstanceOf(StatsStoreException.class)
                .hasMessageContaining(String.valueOf(v + 5));

        assertThat(Files.readAllBytes(file)).isEqualTo(before);
        assertThat(dir.resolve("stats.db.v" + (v + 5) + ".bak")).doesNotExist();
    }

    @Test
    void failedMigrationLeavesFileAtPreviousVersion() throws Exception {
        Path file = dir.resolve("stats.db");
        MigrationSet bundled = MigrationSet.bundled();
        StatsStore.open(file, bundled).close();
        int v = bundled.latestVersion();
        MigrationSet broken = bundled.with(new Migration(v + 1, "broken",
                "ALTER TABLE player ADD COLUMN ok TEXT;\nALTER TABLE missing_table ADD COLUMN x TEXT;"));

        assertThatThrownBy(() -> StatsStore.open(file, broken)).isInstanceOf(StatsStoreException.class);

        assertThat(userVersion(file)).isEqualTo(v);
        assertThat(columns(file, "player")).doesNotContain("ok");
    }

    @Test
    void bundledMigrationsAreNumberedWithoutGaps() {
        List<Migration> all = MigrationSet.bundled().migrations();
        for (int i = 0; i < all.size(); i++) {
            assertThat(all.get(i).version()).isEqualTo(i + 1);
        }
        assertThat(all).isNotEmpty();
    }

    @Test
    void everyBundledSqlResourceIsListedInTheIndex() throws Exception {
        Path resources = Path.of(MigrationSet.class.getResource("/stats/migrations/index.txt").toURI()).getParent();
        List<String> files = new ArrayList<>();
        try (var stream = Files.list(resources)) {
            stream.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".sql")).sorted().forEach(files::add);
        }
        List<String> listed = MigrationSet.bundled().migrations().stream().map(Migration::fileName).sorted().toList();
        assertThat(listed).isEqualTo(files);
    }

    private static int userVersion(Path file) throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
                var rs = c.createStatement().executeQuery("PRAGMA user_version")) {
            return rs.getInt(1);
        }
    }

    private static List<String> tables(Path file) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
                var rs = c.createStatement().executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private static List<String> columns(Path file, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
                var rs = c.createStatement().executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) {
                out.add(rs.getString("name"));
            }
        }
        return out;
    }
}
