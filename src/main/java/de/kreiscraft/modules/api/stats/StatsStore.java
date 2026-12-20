package de.kreiscraft.modules.api.stats;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * SQLite stats database. Uses the {@code org.sqlite.JDBC} driver Paper bundles, so there is no
 * compile-time dependency on it.
 *
 * <p>All methods are thread-safe and may block on disk; call them off the main thread.
 */
public final class StatsStore implements AutoCloseable {

    private static final String BACKUP_PREFIX = ".v";
    private static final String BACKUP_SUFFIX = ".bak";

    private static final byte[] SQLITE_MAGIC = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    private static final int HEADER_SIZE = 100;
    private static final int USER_VERSION_OFFSET = 60;

    private final Connection connection;
    private final Connection reader;
    private final Object readerLock = new Object();
    private final int userVersion;

    private StatsStore(Connection connection, Connection reader, int userVersion) {
        this.connection = connection;
        this.reader = reader;
        this.userVersion = userVersion;
    }

    /**
     * Opens {@code file}, applying pending migrations first. Nothing else touches the file before
     * the migrations finish. An existing file is copied to {@code <file>.v<old>.bak} before it is
     * migrated; only the latest backup is kept. Once migrated, the database switches to WAL mode and
     * a second, read-only connection is opened for {@link #read}, so reads never wait for a write.
     *
     * @throws StatsStoreException if the file is newer than the code or a migration fails; the
     *     file is left at its last good version (or untouched).
     */
    public static StatsStore open(Path file, MigrationSet migrations) throws StatsStoreException {
        int current = readUserVersion(file);
        if (current > migrations.latestVersion()) {
            throw new StatsStoreException("stats database " + file.getFileName() + " has schema version " + current
                    + " but this plugin only knows version " + migrations.latestVersion()
                    + "; leaving it untouched");
        }
        if (current > 0 && current < migrations.latestVersion()) {
            backup(file, current);
        }
        Connection connection = null;
        Connection reader = null;
        try {
            connection = connect(file);
            for (Migration migration : migrations.after(current)) {
                apply(connection, migration);
            }
            if (enableWal(connection)) {
                reader = connect(file);
                try (Statement s = reader.createStatement()) {
                    s.execute("PRAGMA query_only = ON");
                }
            }
            return new StatsStore(connection, reader, migrations.latestVersion());
        } catch (SQLException e) {
            closeQuietly(reader);
            closeQuietly(connection);
            throw new StatsStoreException("failed to open stats database " + file.getFileName(), e);
        } catch (StatsStoreException e) {
            closeQuietly(reader);
            closeQuietly(connection);
            throw e;
        }
    }

    /** The schema version this store runs at. */
    public int userVersion() {
        return userVersion;
    }

    /**
     * Upserts the player with the latest name and marks them online ({@code last_seen_at} NULL).
     * The earliest known first-join time wins.
     */
    public synchronized void recordJoin(UUID uuid, String name, long firstJoinedAt) throws StatsStoreException {
        inTransaction(() -> upsertPlayer(uuid, name, firstJoinedAt, null, true));
    }

    /** Stores a session's final statistics and marks the player last seen at {@code seenAt}. */
    public synchronized void recordQuit(UUID uuid, String name, long firstJoinedAt, StatsReading reading,
            long seenAt) throws StatsStoreException {
        inTransaction(() -> {
            upsertPlayer(uuid, name, firstJoinedAt, seenAt, true);
            writeReading(uuid, reading);
        });
    }

    /**
     * Replaces the player's stats and distance rows and the tally lists present in {@code reading}.
     * The player must already exist.
     */
    public synchronized void replaceStats(UUID uuid, StatsReading reading) throws StatsStoreException {
        inTransaction(() -> writeReading(uuid, reading));
    }

    /** Adds one to a favourite entry of a known player, creating it at one. */
    public synchronized void incrementTally(UUID uuid, String list, String id, String name)
            throws StatsStoreException {
        inTransaction(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO tally (uuid, list, id, name, count) VALUES (?, ?, ?, ?, 1) "
                            + "ON CONFLICT(uuid, list, id) DO UPDATE SET count = count + 1")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, list);
                ps.setString(3, id);
                ps.setString(4, name);
                ps.executeUpdate();
            }
        });
    }

    /**
     * Stores freshly read statistics of many players in one transaction. Unknown players are
     * created (offline at {@link PlayerRefresh#lastSeenAt()}); known players keep their
     * {@code last_seen_at} and only get the latest name, earliest first join and new statistics.
     */
    public synchronized void recordRefreshes(List<PlayerRefresh> refreshes) throws StatsStoreException {
        if (refreshes.isEmpty()) {
            return;
        }
        inTransaction(() -> {
            try (PreparedStatement upsert = connection.prepareStatement(upsertPlayerSql(false));
                    ReadingStatements stmts = prepareReadingStatements()) {
                for (PlayerRefresh refresh : refreshes) {
                    bindUpsertPlayer(upsert, refresh.uuid(), refresh.name(), refresh.firstJoinedAt(),
                            refresh.lastSeenAt());
                    upsert.executeUpdate();
                    writeReading(stmts, refresh.uuid(), refresh.reading());
                }
            }
        });
    }

    /**
     * Gives every player still marked online who is not in {@code reallyOnline} a last-seen time,
     * so a crash or restart does not leave them online forever.
     */
    public synchronized void closeStaleSessions(Set<UUID> reallyOnline, long seenAt) throws StatsStoreException {
        inTransaction(() -> {
            List<String> stale = new ArrayList<>();
            try (Statement s = connection.createStatement();
                    ResultSet rs = s.executeQuery("SELECT uuid FROM player WHERE last_seen_at IS NULL")) {
                while (rs.next()) {
                    stale.add(rs.getString(1));
                }
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE player SET last_seen_at = ? WHERE uuid = ?")) {
                for (String uuid : stale) {
                    if (!reallyOnline.contains(UUID.fromString(uuid))) {
                        ps.setLong(1, seenAt);
                        ps.setString(2, uuid);
                        ps.executeUpdate();
                    }
                }
            }
        });
    }

    /**
     * Empties the caches of vanilla data ({@code stat}, {@code distance_mode} and {@code tally},
     * the plugin-tracked {@code bred} counts included) and the activity feed ({@code event}).
     * Players are kept.
     */
    public synchronized void clearAll() throws StatsStoreException {
        inTransaction(() -> {
            try (Statement s = connection.createStatement()) {
                s.executeUpdate("DELETE FROM stat");
                s.executeUpdate("DELETE FROM distance_mode");
                s.executeUpdate("DELETE FROM tally");
                s.executeUpdate("DELETE FROM event");
            }
        });
    }

    /** Writes a consistent copy of the whole database to {@code target}, which must not exist yet. */
    public synchronized void backupTo(Path target) throws StatsStoreException {
        try {
            vacuumInto(connection, target);
        } catch (SQLException e) {
            throw new StatsStoreException("failed to back up the stats database to " + target.getFileName(), e);
        }
    }

    /** Every player row, hidden ones included, with its stored statistics. */
    public synchronized List<StoredPlayer> loadPlayers() throws StatsStoreException {
        try {
            Map<String, Map<String, Double>> stats = loadPairs("SELECT uuid, key, value FROM stat");
            Map<String, Map<String, Double>> distances = loadPairs("SELECT uuid, mode, blocks FROM distance_mode");
            Map<String, Map<String, List<Tally>>> tallies = loadTallies();
            List<StoredPlayer> players = new ArrayList<>();
            try (Statement s = connection.createStatement();
                    ResultSet rs = s.executeQuery(
                            "SELECT uuid, name, first_joined_at, last_seen_at, hidden FROM player")) {
                while (rs.next()) {
                    String uuid = rs.getString("uuid");
                    long lastSeen = rs.getLong("last_seen_at");
                    boolean online = rs.wasNull();
                    players.add(new StoredPlayer(UUID.fromString(uuid), rs.getString("name"),
                            rs.getLong("first_joined_at"), online ? null : lastSeen,
                            rs.getInt("hidden") != 0, stats.getOrDefault(uuid, Map.of()),
                            distances.getOrDefault(uuid, Map.of()), tallies.getOrDefault(uuid, Map.of())));
                }
            }
            return players;
        } catch (SQLException e) {
            throw new StatsStoreException("failed to read players", e);
        }
    }

    /** Uuids of every hidden player. */
    public synchronized Set<UUID> hiddenPlayers() throws StatsStoreException {
        Set<UUID> hidden = new HashSet<>();
        try (Statement s = connection.createStatement();
                ResultSet rs = s.executeQuery("SELECT uuid FROM player WHERE hidden <> 0")) {
            while (rs.next()) {
                hidden.add(UUID.fromString(rs.getString(1)));
            }
        } catch (SQLException e) {
            throw new StatsStoreException("failed to read hidden players", e);
        }
        return hidden;
    }

    /**
     * Finds a stored player by uuid or by exact name (case-insensitive). When several players share
     * a name, the one online now wins, then the one seen last.
     */
    synchronized Optional<KnownPlayer> findPlayer(String uuidOrName) throws StatsStoreException {
        UUID uuid = parseUuid(uuidOrName);
        String sql = "SELECT uuid, name, hidden FROM player WHERE "
                + (uuid != null ? "uuid = ?" : "name = ? COLLATE NOCASE")
                + " ORDER BY last_seen_at IS NULL DESC, last_seen_at DESC LIMIT 1";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, uuid != null ? uuid.toString() : uuidOrName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next()
                        ? Optional.of(new KnownPlayer(UUID.fromString(rs.getString(1)), rs.getString(2),
                                rs.getInt(3) != 0))
                        : Optional.empty();
            }
        } catch (SQLException e) {
            throw new StatsStoreException("failed to look up a player", e);
        }
    }

    /** Sets the {@code hidden} flag of a known player. */
    public synchronized void setHidden(UUID uuid, boolean hidden) throws StatsStoreException {
        inTransaction(() -> {
            try (PreparedStatement ps = connection.prepareStatement("UPDATE player SET hidden = ? WHERE uuid = ?")) {
                ps.setInt(1, hidden ? 1 : 0);
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            }
        });
    }

    private static UUID parseUuid(String text) {
        try {
            return text.length() == 36 ? UUID.fromString(text) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Work against a connection of the store; used by {@link EventLog}. */
    @FunctionalInterface
    interface SqlQuery<T> {
        T run(Connection connection) throws SQLException;
    }

    /**
     * Runs a read-only query on the reader connection, which never waits for the writer. Without
     * WAL (a file system that cannot do it) the writer's connection is shared instead.
     */
    <T> T read(SqlQuery<T> query) throws StatsStoreException {
        if (reader == null) {
            synchronized (this) {
                return runRead(query, connection);
            }
        }
        synchronized (readerLock) {
            return runRead(query, reader);
        }
    }

    private static <T> T runRead(SqlQuery<T> query, Connection on) throws StatsStoreException {
        try {
            return query.run(on);
        } catch (SQLException e) {
            throw new StatsStoreException("stats database read failed", e);
        }
    }

    /** Runs {@code work} in one transaction and returns its result. */
    synchronized <T> T write(SqlQuery<T> work) throws StatsStoreException {
        AtomicReference<T> result = new AtomicReference<>();
        inTransaction(() -> result.set(work.run(connection)));
        return result.get();
    }

    @Override
    public synchronized void close() {
        synchronized (readerLock) {
            closeQuietly(reader);
        }
        closeQuietly(connection);
    }

    @FunctionalInterface
    private interface SqlWork {
        void run() throws SQLException;
    }

    private void inTransaction(SqlWork work) throws StatsStoreException {
        try {
            connection.setAutoCommit(false);
            try {
                work.run();
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new StatsStoreException("stats database write failed", e);
        }
    }

    private static String upsertPlayerSql(boolean overwriteLastSeen) {
        return "INSERT INTO player (uuid, name, first_joined_at, last_seen_at) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT(uuid) DO UPDATE SET name = excluded.name, "
                + "first_joined_at = MIN(first_joined_at, excluded.first_joined_at)"
                + (overwriteLastSeen ? ", last_seen_at = excluded.last_seen_at" : "");
    }

    private static void bindUpsertPlayer(PreparedStatement ps, UUID uuid, String name, long firstJoinedAt,
            Long lastSeenAt) throws SQLException {
        ps.setString(1, uuid.toString());
        ps.setString(2, name);
        ps.setLong(3, firstJoinedAt);
        if (lastSeenAt == null) {
            ps.setNull(4, Types.INTEGER);
        } else {
            ps.setLong(4, lastSeenAt);
        }
    }

    /**
     * Inserts the player or updates the latest name and earliest first join. {@code lastSeenAt} is
     * written to an existing row only when {@code overwriteLastSeen} is set; a new row always gets it.
     */
    private void upsertPlayer(UUID uuid, String name, long firstJoinedAt, Long lastSeenAt,
            boolean overwriteLastSeen) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(upsertPlayerSql(overwriteLastSeen))) {
            bindUpsertPlayer(ps, uuid, name, firstJoinedAt, lastSeenAt);
            ps.executeUpdate();
        }
    }

    private void writeReading(UUID uuid, StatsReading reading) throws SQLException {
        try (ReadingStatements stmts = prepareReadingStatements()) {
            writeReading(stmts, uuid, reading);
        }
    }

    private void writeReading(ReadingStatements stmts, UUID uuid, StatsReading reading) throws SQLException {
        String id = uuid.toString();
        stmts.deleteStat.setString(1, id);
        stmts.deleteStat.executeUpdate();
        stmts.deleteDistance.setString(1, id);
        stmts.deleteDistance.executeUpdate();
        if (!reading.stats().isEmpty()) {
            for (Map.Entry<String, Double> e : reading.stats().entrySet()) {
                stmts.insertStat.setString(1, id);
                stmts.insertStat.setString(2, e.getKey());
                stmts.insertStat.setDouble(3, e.getValue());
                stmts.insertStat.addBatch();
            }
            stmts.insertStat.executeBatch();
        }
        if (!reading.distanceByMode().isEmpty()) {
            for (Map.Entry<String, Double> e : reading.distanceByMode().entrySet()) {
                stmts.insertDistance.setString(1, id);
                stmts.insertDistance.setString(2, e.getKey());
                stmts.insertDistance.setDouble(3, e.getValue());
                stmts.insertDistance.addBatch();
            }
            stmts.insertDistance.executeBatch();
        }
        for (Map.Entry<String, List<Tally>> list : reading.tallies().entrySet()) {
            stmts.deleteTally.setString(1, id);
            stmts.deleteTally.setString(2, list.getKey());
            stmts.deleteTally.executeUpdate();
            List<Tally> entries = list.getValue();
            if (!entries.isEmpty()) {
                for (Tally tally : entries) {
                    stmts.insertTally.setString(1, id);
                    stmts.insertTally.setString(2, list.getKey());
                    stmts.insertTally.setString(3, tally.id());
                    stmts.insertTally.setString(4, tally.name());
                    stmts.insertTally.setLong(5, tally.count());
                    stmts.insertTally.addBatch();
                }
                stmts.insertTally.executeBatch();
            }
        }
    }

    private ReadingStatements prepareReadingStatements() throws SQLException {
        PreparedStatement deleteStat = null;
        PreparedStatement deleteDistance = null;
        PreparedStatement insertStat = null;
        PreparedStatement insertDistance = null;
        PreparedStatement deleteTally = null;
        PreparedStatement insertTally = null;
        try {
            deleteStat = connection.prepareStatement("DELETE FROM stat WHERE uuid = ?");
            deleteDistance = connection.prepareStatement("DELETE FROM distance_mode WHERE uuid = ?");
            insertStat = connection.prepareStatement("INSERT INTO stat (uuid, key, value) VALUES (?, ?, ?)");
            insertDistance = connection.prepareStatement(
                    "INSERT INTO distance_mode (uuid, mode, blocks) VALUES (?, ?, ?)");
            deleteTally = connection.prepareStatement("DELETE FROM tally WHERE uuid = ? AND list = ?");
            insertTally = connection.prepareStatement(
                    "INSERT INTO tally (uuid, list, id, name, count) VALUES (?, ?, ?, ?, ?)");
            return new ReadingStatements(deleteStat, deleteDistance, insertStat, insertDistance, deleteTally,
                    insertTally);
        } catch (SQLException e) {
            closeQuietly(insertTally);
            closeQuietly(deleteTally);
            closeQuietly(insertDistance);
            closeQuietly(insertStat);
            closeQuietly(deleteDistance);
            closeQuietly(deleteStat);
            throw e;
        }
    }

    private record ReadingStatements(PreparedStatement deleteStat, PreparedStatement deleteDistance,
            PreparedStatement insertStat, PreparedStatement insertDistance, PreparedStatement deleteTally,
            PreparedStatement insertTally) implements AutoCloseable {

        @Override
        public void close() throws SQLException {
            SQLException first = null;
            for (PreparedStatement ps : new PreparedStatement[] {
                    insertTally, deleteTally, insertDistance, insertStat, deleteDistance, deleteStat
            }) {
                try {
                    ps.close();
                } catch (SQLException e) {
                    if (first == null) {
                        first = e;
                    } else {
                        first.addSuppressed(e);
                    }
                }
            }
            if (first != null) {
                throw first;
            }
        }
    }

    private static void closeQuietly(PreparedStatement ps) {
        if (ps == null) {
            return;
        }
        try {
            ps.close();
        } catch (SQLException ignored) {
            // Best-effort cleanup on prepare failure.
        }
    }

    private Map<String, Map<String, Double>> loadPairs(String sql) throws SQLException {
        Map<String, Map<String, Double>> out = new HashMap<>();
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.computeIfAbsent(rs.getString(1), k -> new LinkedHashMap<>()).put(rs.getString(2),
                        rs.getDouble(3));
            }
        }
        return out;
    }

    private Map<String, Map<String, List<Tally>>> loadTallies() throws SQLException {
        Map<String, Map<String, List<Tally>>> out = new HashMap<>();
        try (Statement s = connection.createStatement();
                ResultSet rs = s.executeQuery(
                        "SELECT uuid, list, id, name, count FROM tally ORDER BY count DESC, id")) {
            while (rs.next()) {
                out.computeIfAbsent(rs.getString("uuid"), k -> new LinkedHashMap<>())
                        .computeIfAbsent(rs.getString("list"), k -> new ArrayList<>())
                        .add(new Tally(rs.getString("id"), rs.getString("name"), rs.getLong("count")));
            }
        }
        return out;
    }

    /**
     * Reads {@code user_version} straight from the file header when that is safe, so a file this
     * plugin refuses to open is never opened by SQLite at all (which would create WAL side files).
     * Falls back to a connection when a WAL still holds changes the header does not show.
     */
    private static int readUserVersion(Path file) throws StatsStoreException {
        if (!Files.exists(file)) {
            return 0;
        }
        Integer fromHeader = headerUserVersion(file);
        if (fromHeader != null) {
            return fromHeader;
        }
        try (Connection c = connect(file);
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("PRAGMA user_version")) {
            return rs.getInt(1);
        } catch (SQLException e) {
            throw new StatsStoreException("failed to read stats database " + file.getFileName(), e);
        }
    }

    private static Integer headerUserVersion(Path file) {
        try {
            Path wal = file.resolveSibling(file.getFileName() + "-wal");
            if (Files.exists(wal) && Files.size(wal) > 0) {
                return null;
            }
            ByteBuffer header = ByteBuffer.allocate(HEADER_SIZE);
            try (SeekableByteChannel channel = Files.newByteChannel(file)) {
                while (header.hasRemaining() && channel.read(header) >= 0) {
                    // keep reading until the header is complete or the file ends
                }
            }
            if (header.hasRemaining()) {
                return null;
            }
            for (int i = 0; i < SQLITE_MAGIC.length; i++) {
                if (header.get(i) != SQLITE_MAGIC[i]) {
                    return null;
                }
            }
            return header.getInt(USER_VERSION_OFFSET);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Copies the database to {@code <file>.v<version>.bak} with {@code VACUUM INTO}, which is
     * consistent even when changes still sit in a WAL, and drops older backups.
     */
    private static void backup(Path file, int version) throws StatsStoreException {
        Path directory = file.toAbsolutePath().getParent();
        String base = file.getFileName().toString();
        try {
            try (DirectoryStream<Path> old = Files.newDirectoryStream(directory,
                    base + BACKUP_PREFIX + "*" + BACKUP_SUFFIX)) {
                for (Path path : old) {
                    Files.deleteIfExists(path);
                }
            }
        } catch (IOException e) {
            throw new StatsStoreException("failed to back up stats database before migrating", e);
        }
        try (Connection c = connect(file)) {
            vacuumInto(c, directory.resolve(base + BACKUP_PREFIX + version + BACKUP_SUFFIX));
        } catch (SQLException e) {
            throw new StatsStoreException("failed to back up stats database before migrating", e);
        }
    }

    private static void vacuumInto(Connection connection, Path target) throws SQLException {
        try (Statement s = connection.createStatement()) {
            s.execute("VACUUM INTO '" + target.toAbsolutePath().toString().replace("'", "''") + "'");
        }
    }

    /** Switches the database to WAL mode; {@code false} if the file system cannot do it. */
    private static boolean enableWal(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement(); ResultSet rs = s.executeQuery("PRAGMA journal_mode = WAL")) {
            return rs.next() && "wal".equalsIgnoreCase(rs.getString(1));
        }
    }

    private static Connection connect(Path file) throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA busy_timeout = 5000");
        }
        return connection;
    }

    private static void apply(Connection connection, Migration migration) throws StatsStoreException {
        try {
            connection.setAutoCommit(false);
            try (Statement s = connection.createStatement()) {
                for (String statement : migration.statements()) {
                    s.execute(statement);
                }
                s.execute("PRAGMA user_version = " + migration.version());
            }
            connection.commit();
        } catch (SQLException e) {
            try {
                connection.rollback();
            } catch (SQLException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            throw new StatsStoreException("stats migration " + migration.fileName() + " failed", e);
        } finally {
            try {
                connection.setAutoCommit(true);
            } catch (SQLException ignored) {
                // The connection is discarded after a failed migration.
            }
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Nothing left to do.
        }
    }
}
