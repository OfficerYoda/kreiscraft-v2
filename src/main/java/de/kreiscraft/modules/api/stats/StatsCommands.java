package de.kreiscraft.modules.api.stats;

import de.kreiscraft.core.module.ModuleContext;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;

/** Registers {@code /stats} with the subcommands the stats feature offers. */
public final class StatsCommands {

    private StatsCommands() {}

    /**
     * Registers {@code /stats} and the listener that blocks joins during a reset. The command works
     * even while the feature is unavailable; its subcommands then say so.
     */
    public static void register(ModuleContext ctx, StatsFeature feature, StatsConfig config, Clock clock) {
        Server server = ctx.plugin().getServer();
        StatsReset reset = null;
        if (feature.service() != null) {
            reset = new StatsReset(server, ctx.scheduler(), feature.service(), feature.refresher(),
                    feature.collector(), new OnlineStatWiper()::wipe, () -> statsDirectory(server),
                    StatsCommands::dataVersion,
                    ctx.plugin().getDataFolder().toPath(), clock, config.batchSize(), ctx.plugin().getLogger());
            ctx.events().register(new StatsResetJoinGuard(reset::joinsBlocked, ctx.messages()));
            feature.onStop(reset::cancel);
        }
        StatsReset available = reset;
        ctx.commands().register(StatsCommand.build(subcommands(ctx, () -> available, clock)),
                "Manage the player statistics");
    }

    /** Every subcommand of {@code /stats}. Add one line per new subcommand. */
    static List<StatsSubcommand> subcommands(ModuleContext ctx, java.util.function.Supplier<StatsReset> reset,
            Clock clock) {
        List<StatsSubcommand> subcommands = new ArrayList<>();
        subcommands.add(new ResetSubcommand(reset, new ResetConfirmations(clock,
                Duration.ofSeconds(ResetSubcommand.WINDOW_SECONDS)), ctx.messages()));
        return subcommands;
    }

    private static Path statsDirectory(Server server) {
        List<Path> candidates = new ArrayList<>();
        List<World> worlds = server.getWorlds();
        if (!worlds.isEmpty()) {
            World main = worlds.get(0);
            candidates.add(main.getWorldFolder().toPath());
            candidates.add(server.getWorldContainer().toPath().resolve(main.getName()));
        } else {
            candidates.add(server.getWorldContainer().toPath().resolve("world"));
        }
        return OfflineStatsFiles.locate(candidates);
    }

    @SuppressWarnings("deprecation")
    private static int dataVersion() {
        return Bukkit.getUnsafe().getDataVersion();
    }
}
