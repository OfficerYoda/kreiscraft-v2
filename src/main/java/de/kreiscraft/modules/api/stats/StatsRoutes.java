package de.kreiscraft.modules.api.stats;

import io.javalin.Javalin;
import io.javalin.http.Handler;
import java.util.Map;

/**
 * Javalin handlers of the {@code /stats/*} endpoints. They answer from {@link StatsSnapshotHolder}
 * only and never call Bukkit. Add each new endpoint here, wrapped in {@link #snapshotHandler}.
 */
public final class StatsRoutes {

    static final String CACHE_CONTROL = "public, max-age=30";

    private StatsRoutes() {}

    public static void register(Javalin app, StatsSnapshotHolder snapshots) {
        app.get("/stats/players", snapshotHandler(snapshots, snapshot -> snapshot.summaries()));
    }

    /** Wraps a handler so it answers {@code 503 stats_unavailable} while there is no snapshot. */
    static Handler snapshotHandler(StatsSnapshotHolder snapshots, SnapshotResponse response) {
        return ctx -> {
            StatsSnapshot snapshot = snapshots.current();
            if (snapshot == null) {
                ctx.status(503).json(Map.of("error", "stats_unavailable"));
                return;
            }
            ctx.header("Cache-Control", CACHE_CONTROL);
            ctx.json(response.body(snapshot));
        };
    }

    @FunctionalInterface
    interface SnapshotResponse {
        Object body(StatsSnapshot snapshot);
    }
}
