package de.kreiscraft.modules.api.stats;

import io.javalin.Javalin;
import io.javalin.http.Context;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * {@code GET /records/feed}. Unlike the snapshot endpoints this one reads SQLite on the request
 * thread (never Bukkit), because the feed is append-only and paged by keyset. It is ready when the
 * snapshot endpoints are: it answers {@code 503} until the snapshot holder has a snapshot.
 */
public final class StatsEventRoutes {

    static final String CACHE_CONTROL = "public, max-age=5";

    private static final Pattern UUID_FORMAT = Pattern
            .compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern INTEGER = Pattern.compile("[0-9]{1,9}");

    private StatsEventRoutes() {}

    /**
     * @param snapshots readiness gate: empty until the first sweep has finished and during a reset
     * @param log the feed, or {@code null} while the feature is unavailable
     */
    public static void register(Javalin app, StatsSnapshotHolder snapshots, Supplier<EventLog> log) {
        app.get("/records/feed", ctx -> handle(ctx, snapshots.current() == null ? null : log.get()));
    }

    private static void handle(Context ctx, EventLog log) {
        if (log == null) {
            unavailable(ctx);
            return;
        }
        EventQuery query;
        try {
            query = parse(ctx);
        } catch (IllegalArgumentException e) {
            ctx.status(400).json(Map.of("error", "invalid_query"));
            return;
        }
        try {
            ActivityEventPage page = log.page(query);
            ctx.header("Cache-Control", CACHE_CONTROL);
            ctx.json(page);
        } catch (StatsStoreException e) {
            unavailable(ctx);
        }
    }

    private static void unavailable(Context ctx) {
        ctx.status(503).json(Map.of("error", "stats_unavailable"));
    }

    private static EventQuery parse(Context ctx) {
        String limit = ctx.queryParam("limit");
        if (limit != null && !INTEGER.matcher(limit).matches()) {
            throw new IllegalArgumentException("limit");
        }
        String playerId = ctx.queryParam("playerId");
        if (playerId != null && !UUID_FORMAT.matcher(playerId).matches()) {
            throw new IllegalArgumentException("playerId");
        }
        return new EventQuery(limit == null ? EventQuery.DEFAULT_LIMIT : Integer.parseInt(limit),
                ctx.queryParam("before"), playerId == null ? null : UUID.fromString(playerId),
                ctx.queryParam("type"));
    }
}
