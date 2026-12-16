package de.kreiscraft.modules.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.core.module.Module;
import de.kreiscraft.core.module.ModuleContext;
import de.kreiscraft.core.module.ModuleException;
import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.modules.api.metrics.ServerMetricsCollector;
import de.kreiscraft.modules.api.verification.LinkGuiPrompt;
import de.kreiscraft.modules.api.verification.VerificationService;
import de.kreiscraft.modules.api.verification.WhitelistRequests;
import de.kreiscraft.modules.api.verification.WhitelistReview;
import de.kreiscraft.modules.api.scene.SceneEvents;
import de.kreiscraft.modules.api.stats.StatsCommand;
import de.kreiscraft.modules.api.stats.StatsCommands;
import de.kreiscraft.modules.api.stats.StatsFeature;
import de.kreiscraft.shared.chat.ChatBridge;
import de.kreiscraft.shared.gui.Gui;
import de.kreiscraft.shared.whitelist.WhitelistService;
import java.time.Clock;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.serialize.SerializationException;

/**
 * Javalin HTTP/WebSocket API module.
 *
 * <p>Wires together {@link ApiServer}, {@link VerificationService}, {@link ServerMetricsCollector},
 * and {@link LinkGuiPrompt}, then starts the Javalin server on the configured host/port.
 *
 * <p>Networking, cookies, heartbeat and HTTP timeout changes rebuild the embedded server on
 * reload. Metrics refresh and verification timeouts are baked into longer-lived services and
 * require a full plugin restart; existing browser links survive embedded-server restarts. The
 * {@code stats} settings are read once at enable and likewise need a restart.
 */
public final class ApiModule implements Module {

    // ---- lifecycle state ----
    private ApiConfig config;
    private ApiServer server;
    private VerificationService verification;
    private ServerMetricsCollector metricsCollector;
    private SceneEvents scene;
    private WhitelistRequests whitelistRequests;
    private WhitelistReview whitelistReview;
    private StatsFeature stats = StatsFeature.unavailable();
    private ResourcePack resourcePack;
    private volatile java.net.URI resourcePackUrl;

    // ---- stored from enable() for use in onConfigReload() ----
    private LinkGuiPrompt linkPrompt;
    private ChatBridge chatBridge;
    private WhitelistService whitelist;
    private MessageService messages;
    private Scheduler scheduler;
    private Server bukkitServer;
    private Logger logger;

    @Override
    public String id() {
        return "api";
    }

    @Override
    public void enable(ModuleContext ctx) {
        try {
            this.config = ctx.moduleConfig().get(ApiConfig.class);
        } catch (SerializationException e) {
            throw new ModuleException("failed to load config for module " + id(), e);
        }

        this.chatBridge = ctx.services().get(ChatBridge.class);
        this.whitelist = ctx.services().get(WhitelistService.class);
        var gui = ctx.services().get(Gui.class);

        this.messages = ctx.messages();
        this.scheduler = ctx.scheduler();
        this.bukkitServer = ctx.plugin().getServer();
        this.logger = ctx.plugin().getLogger();

        this.verification =
                new VerificationService(scheduler, config.verificationTimeout(), Clock.systemUTC());
        this.metricsCollector =
                new ServerMetricsCollector(bukkitServer, scheduler, config.metricsRefreshInterval());
        this.linkPrompt = new LinkGuiPrompt(gui, messages);
        this.scene = new SceneEvents(bukkitServer, scheduler);
        ctx.events().register(scene);
        this.whitelistRequests = new WhitelistRequests(
                ctx.plugin().getDataFolder().toPath().resolve("whitelist-requests"),
                new ObjectMapper(), Clock.systemUTC(),
                entry -> scheduler.runOnMain(() -> whitelistReview.submitted(entry)));
        this.whitelistReview = new WhitelistReview(whitelistRequests, whitelist, gui, messages,
                scheduler, bukkitServer, logger);
        ctx.events().register(whitelistReview);
        ctx.commands().register(whitelistReview.command(), "Review whitelist requests in-game");

        this.stats = StatsFeature.start(config.stats(), ctx.plugin().getDataFolder().toPath(), bukkitServer,
                scheduler, ctx.events(), logger, Clock.systemUTC());
        if (stats.service() != null) {
            scene.followActivity(stats.service(), scheduler);
        }
        ctx.commands().register(StatsCommand.build(() -> stats.service(), messages, scheduler, bukkitServer,
                StatsCommands.reset(ctx, stats, config.stats(), Clock.systemUTC())), "Manage the player statistics");

        this.resourcePack = ResourcePack.load(getClass().getClassLoader());
        this.resourcePackUrl = parsePackUrl(ctx.moduleConfig());
        ctx.events().register(new ResourcePackListener(resourcePack, () -> resourcePackUrl, messages));

        this.server = buildServer(config);
        this.server.start();

        // Publish so other modules (admin, monitoring) can query verification state.
        ctx.services().publish(VerificationService.class, verification);
    }

    @Override
    public void disable() {
        if (whitelistReview != null) {
            whitelistReview.shutdown();
        }
        if (server != null) {
            server.stop();
        }
        stats.stop();
        if (verification != null) {
            verification.shutdown();
        }
    }

    @Override
    public void onConfigReload(ConfigurationNode moduleConfig) {
        ApiConfig newConfig;
        try {
            newConfig = moduleConfig.get(ApiConfig.class);
        } catch (SerializationException e) {
            throw new ModuleException("failed to reload config for module " + id(), e);
        }
        boolean requiresRestart =
                !java.util.Objects.equals(newConfig.host(), config.host())
                        || newConfig.port() != config.port()
                        || !newConfig.corsOrigins().equals(config.corsOrigins())
                        || !newConfig.sessionCookie().equals(config.sessionCookie())
                        || !newConfig.heartbeatInterval().equals(config.heartbeatInterval())
                        || !newConfig.asyncTimeout().equals(config.asyncTimeout());
        this.config = newConfig;
        this.resourcePackUrl = parsePackUrl(moduleConfig);
        if (requiresRestart && server != null) {
            server.stop();
            // Reconstruct the server with the updated config.
            // VerificationService and ServerMetricsCollector are NOT rebuilt here because
            // their tuning is baked in at construction and they are not hot-reloadable.
            // The VerificationService reference published during enable() remains valid.
            this.server = buildServer(newConfig);
            this.server.start();
        }
    }

    // ---- private helpers ----

    /** Returns the configured pack URL, or {@code null} (pack not sent) when blank or invalid. */
    private java.net.URI parsePackUrl(ConfigurationNode moduleConfig) {
        String url = moduleConfig.node("resource-pack-url").getString("").trim();
        if (url.isEmpty()) {
            logger.warning("api.resource-pack-url is not set; the resource pack is served but not sent to players");
            return null;
        }
        try {
            return java.net.URI.create(url);
        } catch (IllegalArgumentException e) {
            logger.warning("api.resource-pack-url is invalid: " + e.getMessage());
            return null;
        }
    }

    private ApiServer buildServer(ApiConfig cfg) {
        ObjectMapper mapper = new ObjectMapper();
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return new ApiServer(
                cfg,
                metricsCollector,
                verification,
                linkPrompt,
                whitelist,
                chatBridge,
                messages,
                scheduler,
                bukkitServer,
                mapper,
                logger,
                scene,
                whitelistRequests,
                stats,
                resourcePack);
    }
}
