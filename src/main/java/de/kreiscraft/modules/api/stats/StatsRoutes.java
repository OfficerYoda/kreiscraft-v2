package de.kreiscraft.modules.api.stats;

import io.javalin.Javalin;
import io.javalin.http.ContentType;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import java.util.Map;

/**
 * Javalin handlers of the {@code /records/*} endpoints. They answer from {@link StatsSnapshotHolder}
 * only and never call Bukkit.
 */
public final class StatsRoutes {

    static final String CACHE_CONTROL = "public, max-age=30";

    private StatsRoutes() {}

    public static void register(Javalin app, StatsSnapshotHolder snapshots) {
        app.get("/records/players",
                snapshotHandler(snapshots, (snapshot, ctx) -> new RawJson(snapshot.playersJson(ctx.jsonMapper()))));
        app.get("/records/offline",
                snapshotHandler(snapshots, (snapshot, ctx) -> new RawJson(snapshot.offlineJson(ctx.jsonMapper()))));
        app.get("/records/players/{player}", snapshotHandler(snapshots, StatsRoutes::playerStats));
    }

    /** Wraps a handler so it answers {@code 503 stats_unavailable} while there is no snapshot. */
    static Handler snapshotHandler(StatsSnapshotHolder snapshots, SnapshotResponse response) {
        return ctx -> {
            StatsSnapshot snapshot = snapshots.current();
            if (snapshot == null) {
                ctx.status(503).json(Map.of("error", "stats_unavailable"));
                return;
            }
            Object body = response.body(snapshot, ctx);
            if (body instanceof Failure failure) {
                ctx.status(failure.status()).json(Map.of("error", failure.code()));
                return;
            }
            ctx.header("Cache-Control", CACHE_CONTROL);
            if (body instanceof RawJson raw) {
                ctx.contentType(ContentType.APPLICATION_JSON);
                ctx.result(raw.json());
            } else {
                ctx.json(body);
            }
        };
    }

    private static Object playerStats(StatsSnapshot snapshot, Context ctx) {
        String segment = ctx.pathParam("player");
        if (!PlayerLookup.isValidSegment(segment)) {
            return new Failure(400, "invalid_name");
        }
        return snapshot.lookup().find(segment).<Object>map(player -> PlayerStats.of(player, snapshot.rankings()))
                .orElseGet(() -> new Failure(404, "unknown_player"));
    }

    /** Returned by a {@link SnapshotResponse} to answer {@code {"error": code}} without caching. */
    record Failure(int status, String code) {
    }

    /** Pre-serialized JSON payload cached per immutable {@link StatsSnapshot}. */
    record RawJson(String json) {
    }

    @FunctionalInterface
    interface SnapshotResponse {
        Object body(StatsSnapshot snapshot, Context ctx);
    }
}
