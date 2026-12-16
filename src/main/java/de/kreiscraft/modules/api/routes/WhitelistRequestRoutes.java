package de.kreiscraft.modules.api.routes;

import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.modules.api.dto.WhitelistRequest;
import de.kreiscraft.modules.api.verification.WhitelistRequests;
import de.kreiscraft.shared.whitelist.WhitelistService;
import io.javalin.Javalin;
import io.javalin.http.Context;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

public final class WhitelistRequestRoutes {
    private static final Pattern MC_NAME = Pattern.compile("^[a-zA-Z0-9_]{1,16}$");

    private WhitelistRequestRoutes() {}

    @FunctionalInterface
    private interface Action {
        WhitelistRequests.Result run(boolean whitelisted) throws IOException;
    }

    public static void register(Javalin app, WhitelistRequests requests, WhitelistService whitelist,
            Scheduler scheduler) {
        app.get("/whitelist/{playerName}", ctx -> handle(ctx, false, requests, whitelist, scheduler));
        app.post("/whitelist/{playerName}", ctx -> handle(ctx, true, requests, whitelist, scheduler));
        app.post("/whitelist", ctx -> deliver(ctx, requests, whitelist, scheduler));
    }

    private static void handle(Context ctx, boolean submit, WhitelistRequests requests,
            WhitelistService whitelist, Scheduler scheduler) {
        String name = ctx.pathParam("playerName");
        boolean reopen = "true".equals(ctx.queryParam("reopen"));
        if (!MC_NAME.matcher(name).matches()) {
            ctx.status(400).json(Map.of("error", "invalid_name"));
            return;
        }
        run(ctx, name, whitelist, scheduler, whitelisted -> requests.get(name, submit, whitelisted, reopen));
    }

    private static void deliver(Context ctx, WhitelistRequests requests, WhitelistService whitelist,
            Scheduler scheduler) {
        WhitelistRequest body;
        try {
            body = ctx.bodyAsClass(WhitelistRequest.class);
        } catch (Exception e) {
            body = null;
        }
        if (body == null || body.playerName() == null || body.requestedAt() == null
                || body.submissionId() == null) {
            ctx.status(400).json(Map.of("error", "invalid_body"));
            return;
        }
        if (!MC_NAME.matcher(body.playerName()).matches()) {
            ctx.status(400).json(Map.of("error", "invalid_name"));
            return;
        }
        WhitelistRequest request = body;
        run(ctx, request.playerName(), whitelist, scheduler,
                whitelisted -> requests.deliver(request.playerName(), request.requestedAt(),
                        request.submissionId(), whitelisted));
    }

    private static void run(Context ctx, String name, WhitelistService whitelist, Scheduler scheduler,
            Action action) {
        CompletableFuture<WhitelistRequests.Result> response = new CompletableFuture<>();
        scheduler.runOnMain(() -> {
            try {
                // Avoid getOfflinePlayer's profile lookup for untrusted public names.
                boolean whitelisted = whitelist.allNames().stream().anyMatch(name::equalsIgnoreCase);
                scheduler.runAsync(() -> {
                    try {
                        response.complete(action.run(whitelisted));
                    } catch (IOException e) {
                        response.complete(new WhitelistRequests.Result(503, Map.of("error", "storage_unavailable")));
                    } catch (RuntimeException e) {
                        response.completeExceptionally(e);
                    }
                });
            } catch (RuntimeException e) {
                response.completeExceptionally(e);
            }
        });
        ctx.future(() -> response.thenAccept(result -> ctx.status(result.statusCode()).json(result.body())));
    }
}
