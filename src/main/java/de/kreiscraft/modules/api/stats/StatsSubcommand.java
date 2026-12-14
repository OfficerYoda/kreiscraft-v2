package de.kreiscraft.modules.api.stats;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;

/**
 * One literal below {@code /stats}. Add a class per subcommand and list it in
 * {@link StatsCommands#subcommands}.
 */
interface StatsSubcommand {

    /** The permission needed to use this subcommand; the root shows only to senders who hold one. */
    String permission();

    /** The literal and everything below it. It checks {@link #permission()} itself. */
    LiteralArgumentBuilder<CommandSourceStack> node();
}
