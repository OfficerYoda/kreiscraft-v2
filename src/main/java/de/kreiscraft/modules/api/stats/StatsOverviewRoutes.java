package de.kreiscraft.modules.api.stats;

import io.javalin.Javalin;
import java.util.function.IntSupplier;

/**
 * {@code GET /records/overview}. Answers from the snapshot; the online count comes from a supplier
 * that must be safe to call from the HTTP thread (the server metrics collector), never from Bukkit.
 */
public final class StatsOverviewRoutes {

    private StatsOverviewRoutes() {}

    public static void register(Javalin app, StatsSnapshotHolder snapshots, IntSupplier onlinePlayerCount) {
        app.get("/records/overview", StatsRoutes.snapshotHandler(snapshots,
                (snapshot, ctx) -> new StatsRoutes.RawJson(
                        snapshot.overviewJson(ctx.jsonMapper(), onlinePlayerCount.getAsInt()))));
    }
}
