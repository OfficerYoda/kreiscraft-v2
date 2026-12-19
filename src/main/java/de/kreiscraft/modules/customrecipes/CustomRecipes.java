package de.kreiscraft.modules.customrecipes;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;

public final class CustomRecipes {

    static final NamespacedKey QUARTZ_BLOCK_TO_QUARTZ =
            new NamespacedKey("kreiscraft", "quartz_block_to_quartz");

    private CustomRecipes() {}

    public static void registerAll(Server server) {
        registerQuartzBlockToQuartz(server);
    }

    public static void unregisterAll(Server server) {
        server.removeRecipe(QUARTZ_BLOCK_TO_QUARTZ);
    }

    private static void registerQuartzBlockToQuartz(Server server) {
        if (server.getRecipe(QUARTZ_BLOCK_TO_QUARTZ) != null) {
            return;
        }
        ShapelessRecipe recipe = new ShapelessRecipe(
                QUARTZ_BLOCK_TO_QUARTZ, new ItemStack(Material.QUARTZ, 4));
        recipe.addIngredient(Material.QUARTZ_BLOCK);
        recipe.setGroup("Miscellaneous");
        server.addRecipe(recipe);
    }
}
