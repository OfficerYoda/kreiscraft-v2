package de.kreiscraft.modules.api.stats;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import de.kreiscraft.core.command.SuggestionProviders;
import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.core.scheduler.Scheduler;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.function.Supplier;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;

/**
 * {@code /stats hide <player>} and {@code /stats unhide <player>}: a hidden player is left out of
 * every statistic, rank, leaderboard and feed entry until unhidden. The target is a name or a uuid
 * of a player the stats already know (online or offline).
 */
final class StatsVisibilityCommand {

    static final String PERMISSION = "kreiscraft.api.stats.hide";

    private StatsVisibilityCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> hide(Supplier<StatsService> service, MessageService messages,
            Scheduler scheduler, Server server) {
        return subcommand("hide", true, service, messages, scheduler, server);
    }

    static LiteralArgumentBuilder<CommandSourceStack> unhide(Supplier<StatsService> service,
            MessageService messages, Scheduler scheduler, Server server) {
        return subcommand("unhide", false, service, messages, scheduler, server);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> subcommand(String literal, boolean hide,
            Supplier<StatsService> service, MessageService messages, Scheduler scheduler, Server server) {
        return Commands.literal(literal)
                .requires(source -> source.getSender().hasPermission(PERMISSION))
                .then(Commands.argument("player", StringArgumentType.word())
                        .suggests(SuggestionProviders.onlineAndKnownOfflineProfiles(server, PERMISSION))
                        .executes(context -> {
                            CommandSender sender = context.getSource().getSender();
                            String target = StringArgumentType.getString(context, "player");
                            StatsService stats = service.get();
                            if (stats == null) {
                                messages.send(sender, "api.stats-unavailable");
                                return Command.SINGLE_SUCCESS;
                            }
                            stats.setHidden(target, hide, result -> scheduler
                                    .runOnMain(() -> report(messages, sender, hide, target, result)));
                            return Command.SINGLE_SUCCESS;
                        }));
    }

    private static void report(MessageService messages, CommandSender sender, boolean hide, String target,
            VisibilityResult result) {
        switch (result.status()) {
            case UNKNOWN_PLAYER -> messages.send(sender, "api.stats-unknown-player", "player", target);
            case CHANGED -> messages.send(sender, hide ? "api.stats-hidden" : "api.stats-unhidden", "player",
                    result.name());
            case UNCHANGED -> messages.send(sender, hide ? "api.stats-already-hidden" : "api.stats-not-hidden",
                    "player", result.name());
        }
    }
}
