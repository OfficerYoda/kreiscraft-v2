package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsStoreWalTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final long AT = 1_700_000_000_000L;

    @TempDir
    Path dir;

    private final ExecutorService threads = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "wal-test");
        thread.setDaemon(true);
        return thread;
    });

    @AfterEach
    void tearDown() {
        threads.shutdownNow();
    }

    @Test
    void theDatabaseRunsInWalMode() throws Exception {
        Path file = dir.resolve("stats.db");

        try (StatsStore store = StatsStore.open(file, MigrationSet.bundled())) {
            assertThat(journalMode(file)).isEqualToIgnoringCase("wal");
            store.recordJoin(ALICE, "Alice", 1L);
            assertThat(dir.resolve("stats.db-wal")).exists();
        }

        assertThat(journalMode(file)).isEqualToIgnoringCase("wal");
    }

    @Test
    void theBackupBeforeAMigrationHoldsWritesStillSittingInTheWal() throws Exception {
        Path file = dir.resolve("stats.db");
        MigrationSet bundled = MigrationSet.bundled();
        int old = bundled.latestVersion();
        MigrationSet later = bundled.with(new Migration(old + 1, "later", "ALTER TABLE player ADD COLUMN note TEXT;"));
        try (StatsStore running = StatsStore.open(file, bundled)) {
            running.recordJoin(ALICE, "Alice", 1L);

            try (StatsStore migrated = StatsStore.open(file, later)) {
                assertThat(migrated.userVersion()).isEqualTo(old + 1);
            }
        }

        try (StatsStore backup = StatsStore.open(dir.resolve("stats.db.v" + old + ".bak"), bundled)) {
            assertThat(backup.loadPlayers()).extracting(StoredPlayer::name).containsExactly("Alice");
        }
    }

    @Test
    void aNewerWalFileIsRejectedWithoutChangingOrCreatingAnyFile() throws Exception {
        Path file = dir.resolve("stats.db");
        StatsStore.open(file, MigrationSet.bundled()).close();
        int v = MigrationSet.bundled().latestVersion();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            c.createStatement().execute("PRAGMA user_version = " + (v + 5));
        }
        byte[] before = Files.readAllBytes(file);
        List<String> filesBefore = fileNames();

        assertThatThrownBy(() -> StatsStore.open(file, MigrationSet.bundled()))
                .isInstanceOf(StatsStoreException.class)
                .hasMessageContaining(String.valueOf(v + 5));

        assertThat(Files.readAllBytes(file)).isEqualTo(before);
        assertThat(fileNames()).isEqualTo(filesBefore);
    }

    @Test
    void eventsCanBeReadWhileTheWriterIsInTheMiddleOfATransaction() throws Exception {
        try (StatsStore store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled())) {
            EventLog log = new EventLog(store, Set.of());
            log.append(new NewActivityEvent(ActivityEvent.DEATH, AT, ALICE, null, "fell",
                    new EventData("fall", null, null, null)));
            CountDownLatch writing = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Future<?> writer = threads.submit(() -> store.write(connection -> {
                connection.createStatement().executeUpdate(
                        "INSERT INTO event (type, at, player_uuid, victim_uuid, text, data) "
                                + "VALUES ('death', 1, '" + ALICE + "', NULL, 'later', '{}')");
                writing.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    throw new SQLException(e);
                }
                return null;
            }));
            assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();

            try {
                Future<ActivityEventPage> read = threads.submit(() -> log.page(new EventQuery(30, null, null, null)));
                ActivityEventPage page = read.get(5, TimeUnit.SECONDS);

                assertThat(page.events()).extracting(ActivityEvent::text).containsExactly("fell");
            } finally {
                release.countDown();
            }
            writer.get(5, TimeUnit.SECONDS);
            assertThat(log.page(new EventQuery(30, null, null, null)).events()).hasSize(2);
        }
    }

    @Test
    void closingTheStoreClosesTheEventReaderToo() throws Exception {
        StatsStore store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        EventLog log = new EventLog(store, Set.of());
        log.page(new EventQuery(30, null, null, null));

        store.close();

        assertThatThrownBy(() -> log.page(new EventQuery(30, null, null, null)))
                .isInstanceOf(StatsStoreException.class);
    }

    private List<String> fileNames() throws Exception {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private static String journalMode(Path file) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
                var rs = c.createStatement().executeQuery("PRAGMA journal_mode")) {
            return rs.getString(1);
        }
    }
}
