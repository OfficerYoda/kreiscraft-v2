package de.kreiscraft.modules.api.stats;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import de.kreiscraft.core.module.ModuleContext;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Wires the Bukkit-facing pieces of {@code /stats reset}. */
public final class StatsCommands {

    private StatsCommands() {}

    /**
     * Builds the {@code reset} literal for {@code /stats} and registers the listener that blocks
     * joins while a reset wipes data. The literal works even while the feature is unavailable; it
     * then says so.
     */
    public static LiteralArgumentBuilder<CommandSourceStack> reset(ModuleContext ctx, StatsFeature feature,
            StatsConfig config, Clock clock) {
        Server server = ctx.plugin().getServer();
        StatsReset reset = null;
        if (feature.service() != null) {
            OnlineStatWiper statWiper = new OnlineStatWiper();
            OnlineAdvancementWiper advancementWiper = new OnlineAdvancementWiper(server::advancementIterator);
            Consumer<Player> wiper = player -> {
                statWiper.wipe(player);
                advancementWiper.wipe(player);
            };
            reset = new StatsReset(server, ctx.scheduler(), feature.service(), feature.refresher(),
                    feature.collector(), wiper, () -> statsDirectory(server),
                    () -> advancementsDirectory(server),
                    StatsCommands::dataVersion, ctx.plugin().getDataFolder().toPath(), clock, config.batchSize(),
                    ctx.plugin().getLogger());
            ctx.events().register(new StatsResetJoinGuard(reset::joinsBlocked, ctx.messages()));
            feature.onStop(reset::cancel);
        }
        StatsReset available = reset;
        return new ResetSubcommand(() -> available,
                new ResetConfirmations(clock, Duration.ofSeconds(ResetSubcommand.WINDOW_SECONDS)),
                ctx.messages()).node();
    }

    private static List<Path> worldFolders(Server server) {
        List<Path> candidates = new ArrayList<>();
        List<World> worlds = server.getWorlds();
        if (!worlds.isEmpty()) {
            World main = worlds.get(0);
            candidates.add(main.getWorldFolder().toPath());
            candidates.add(server.getWorldContainer().toPath().resolve(main.getName()));
        } else {
            candidates.add(server.getWorldContainer().toPath().resolve("world"));
        }
        return candidates;
    }

    private static Path statsDirectory(Server server) {
        return OfflineStatsFiles.locate(worldFolders(server));
    }

    private static Path advancementsDirectory(Server server) {
        return OfflineAdvancementFiles.locate(worldFolders(server));
    }

    @SuppressWarnings("deprecation")
    private static int dataVersion() {
        return Bukkit.getUnsafe().getDataVersion();
    }
}
