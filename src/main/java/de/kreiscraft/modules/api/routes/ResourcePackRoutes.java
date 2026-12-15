package de.kreiscraft.modules.api.routes;

import de.kreiscraft.modules.api.ResourcePack;
import io.javalin.Javalin;

public final class ResourcePackRoutes {

    private ResourcePackRoutes() {}

    public static void register(Javalin app, ResourcePack pack) {
        app.get("/resource-pack.zip", ctx -> {
            ctx.header("Cache-Control", "public, max-age=3600");
            ctx.contentType("application/zip").result(pack.bytes());
        });
    }
}
