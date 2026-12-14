package de.kreiscraft.modules.api.stats;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.List;

/** The {@code /stats} root command; every subcommand is added from the list. */
final class StatsCommand {

    private StatsCommand() {}

    static LiteralCommandNode<CommandSourceStack> build(List<StatsSubcommand> subcommands) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("stats")
                .requires(source -> subcommands.stream()
                        .anyMatch(sub -> source.getSender().hasPermission(sub.permission())));
        for (StatsSubcommand subcommand : subcommands) {
            root.then(subcommand.node());
        }
        return root.build();
    }
}
