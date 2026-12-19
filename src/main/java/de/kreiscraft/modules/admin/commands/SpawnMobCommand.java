package de.kreiscraft.modules.admin.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import de.kreiscraft.core.command.SuggestionProviders;
import de.kreiscraft.core.message.MessageService;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

public final class SpawnMobCommand {

    private SpawnMobCommand() {}

    public static LiteralCommandNode<CommandSourceStack> build(MessageService messages) {
        return Commands.literal("spawnmob")
                .requires(
                        src -> src.getSender() instanceof Player
                                && src.getSender()
                                        .hasPermission("kreiscraft.admin.spawnmob"))
                .then(Commands.argument("entityType", StringArgumentType.word())
                        .suggests(SuggestionProviders.entityTypes("kreiscraft.admin.spawnmob"))
                        .executes(ctx -> spawn(
                                messages,
                                (Player) ctx.getSource().getSender(),
                                StringArgumentType.getString(ctx, "entityType"),
                                1))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 1024))
                                .executes(ctx -> spawn(
                                        messages,
                                        (Player) ctx.getSource().getSender(),
                                        StringArgumentType.getString(ctx, "entityType"),
                                        IntegerArgumentType.getInteger(ctx, "count")))))
                .build();
    }

    private static int spawn(MessageService messages, Player player, String typeName, int count) {
        EntityType type = resolveEntityType(typeName);
        if (type == null) {
            messages.send(
                    player,
                    "admin.usage",
                    "usage",
                    "/spawnmob <entityType> [count]");
            return Command.SINGLE_SUCCESS;
        }
        Location loc = player.getLocation();
        World world = loc.getWorld();
        for (int i = 0; i < count; i++) {
            world.spawnEntity(loc, type);
        }
        messages.send(
                player,
                "admin.spawnmob-spawned",
                "count",
                count,
                "entity",
                type.name().toLowerCase());
        return Command.SINGLE_SUCCESS;
    }

    private static EntityType resolveEntityType(String name) {
        try {
            return EntityType.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
