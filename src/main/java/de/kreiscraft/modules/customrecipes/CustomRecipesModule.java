package de.kreiscraft.modules.customrecipes;

import de.kreiscraft.core.module.Module;
import de.kreiscraft.core.module.ModuleContext;
import de.kreiscraft.platform.PaperPlatform;
import org.bukkit.Server;

public final class CustomRecipesModule implements Module {

    private Server server;

    @Override
    public String id() {
        return "custom-recipes";
    }

    @Override
    public void enable(ModuleContext ctx) {
        this.server = ctx.services().get(PaperPlatform.class).server();
        CustomRecipes.registerAll(server);
    }

    @Override
    public void disable() {
        if (server != null) {
            CustomRecipes.unregisterAll(server);
        }
    }
}
