package de.kreiscraft.modules.api.stats;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.core.scheduler.Scheduler;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.function.Supplier;
import org.bukkit.Server;

/**
 * The {@code /stats} command tree. The root has no permission of its own; every subcommand checks
 * its own, so new ones are added with one more {@code .then(...)} line.
 */
public final class StatsCommand {

    private StatsCommand() {}

    /**
     * @param service the running service, or {@code null} while the feature is unavailable
     * @param more further subcommands, each a literal that checks its own permission
     */
    @SafeVarargs
    public static LiteralCommandNode<CommandSourceStack> build(Supplier<StatsService> service,
            MessageService messages, Scheduler scheduler, Server server,
            LiteralArgumentBuilder<CommandSourceStack>... more) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("stats")
                .then(StatsVisibilityCommand.hide(service, messages, scheduler, server))
                .then(StatsVisibilityCommand.unhide(service, messages, scheduler, server));
        for (LiteralArgumentBuilder<CommandSourceStack> subcommand : more) {
            root.then(subcommand);
        }
        return root.build();
    }
}
