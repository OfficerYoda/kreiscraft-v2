package de.kreiscraft.modules.api.stats;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The append-only activity feed in the {@code event} table. Events are never trimmed. Reads page by
 * keyset on {@code (at, seq)} and leave out hidden, excluded and banned players at read time, so old rows
 * of a player who is hidden later disappear too.
 *
 * <p>Thread-safe; blocks on disk, so call it off the main thread.
 */
public final class EventLog {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SELECT = "SELECT e.seq, e.type, e.at, e.player_uuid, e.victim_uuid, e.text, e.data, "
            + "s.name, v.name FROM event e "
            + "LEFT JOIN player s ON s.uuid = e.player_uuid "
            + "LEFT JOIN player v ON v.uuid = e.victim_uuid ";

    private final StatsStore store;
    private final Supplier<Set<UUID>> ineligible;

    public EventLog(StatsStore store, Set<UUID> excluded) {
        this(store, constant(Set.copyOf(excluded)));
    }

    /**
     * @param ineligible uuids left out as subject or victim (excluded and banned players), asked on
     *     every read so changes apply at once; hidden players are filtered through the database
     */
    public EventLog(StatsStore store, Supplier<Set<UUID>> ineligible) {
        this.store = store;
        this.ineligible = ineligible;
    }

    private static Supplier<Set<UUID>> constant(Set<UUID> uuids) {
        return () -> uuids;
    }

    /** Stores {@code event} and returns it as the feed will serve it, including its id. */
    public ActivityEvent append(NewActivityEvent event) throws StatsStoreException {
        return store.write(connection -> {
            long seq;
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO event (type, at, player_uuid, victim_uuid, text, data) VALUES (?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, event.type());
                ps.setLong(2, event.at());
                ps.setString(3, event.subject().toString());
                ps.setString(4, event.victim() == null ? null : event.victim().toString());
                ps.setString(5, event.text());
                ps.setString(6, toJson(event.data()));
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    seq = keys.getLong(1);
                }
            }
            try (PreparedStatement ps = connection.prepareStatement(SELECT + "WHERE e.seq = ?")) {
                ps.setLong(1, seq);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return map(rs);
                }
            }
        });
    }

    /** One page of the feed, newest first. */
    public ActivityEventPage page(EventQuery query) throws StatsStoreException {
        return store.read(connection -> page(connection, query));
    }

    private ActivityEventPage page(Connection connection, EventQuery query) throws SQLException {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder(SELECT).append("WHERE COALESCE(s.hidden, 0) = 0 "
                + "AND COALESCE(v.hidden, 0) = 0 ");
        Set<UUID> excluded = ineligible.get();
        if (!excluded.isEmpty()) {
            List<String> ids = new ArrayList<>(excluded.size());
            for (UUID uuid : excluded) {
                ids.add(uuid.toString());
            }
            String placeholders = String.join(", ", Collections.nCopies(ids.size(), "?"));
            sql.append("AND e.player_uuid NOT IN (").append(placeholders).append(") ");
            args.addAll(ids);
            sql.append("AND (e.victim_uuid IS NULL OR e.victim_uuid NOT IN (").append(placeholders).append(")) ");
            args.addAll(ids);
        }
        if (query.type() != null) {
            sql.append("AND e.type = ? ");
            args.add(query.type());
        }
        if (query.playerId() != null) {
            sql.append("AND (e.player_uuid = ? OR e.victim_uuid = ?) ");
            args.add(query.playerId().toString());
            args.add(query.playerId().toString());
        }
        if (query.before() != null) {
            EventCursor cursor = EventCursor.decode(query.before()).orElseThrow();
            sql.append("AND (e.at, e.seq) < (?, ?) ");
            args.add(cursor.at());
            args.add(cursor.seq());
        }
        sql.append("ORDER BY e.at DESC, e.seq DESC LIMIT ?");
        args.add(query.limit() + 1);

        List<ActivityEvent> events = new ArrayList<>();
        long lastAt = 0;
        long lastSeq = 0;
        boolean more = false;
        try (PreparedStatement ps = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < args.size(); i++) {
                ps.setObject(i + 1, args.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (events.size() == query.limit()) {
                        more = true;
                        break;
                    }
                    events.add(map(rs));
                    lastAt = rs.getLong("at");
                    lastSeq = rs.getLong("seq");
                }
            }
        }
        return new ActivityEventPage(events, more ? EventCursor.encode(lastAt, lastSeq) : null);
    }

    private static ActivityEvent map(ResultSet rs) throws SQLException {
        String subject = rs.getString("player_uuid");
        String subjectName = rs.getString(8);
        String victim = rs.getString("victim_uuid");
        String victimName = rs.getString(9);
        EventData data = fromJson(rs.getString("data"));
        return new ActivityEvent(Long.toString(rs.getLong("seq")), rs.getString("type"), subject,
                subjectName == null ? subject : subjectName, Instant.ofEpochMilli(rs.getLong("at")).toString(),
                rs.getString("text"), data.cause(), data.killerName(),
                victim == null ? null : new ActivityEvent.PlayerRef(victim, victimName == null ? victim : victimName),
                data.weapon(), data.advancement());
    }

    private static String toJson(EventData data) throws SQLException {
        try {
            return JSON.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new SQLException("cannot encode event data", e);
        }
    }

    private static EventData fromJson(String json) throws SQLException {
        try {
            return JSON.readValue(json, EventData.class);
        } catch (JsonProcessingException e) {
            throw new SQLException("cannot decode event data", e);
        }
    }
}
