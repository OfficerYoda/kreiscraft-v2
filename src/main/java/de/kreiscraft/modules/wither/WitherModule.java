package de.kreiscraft.modules.wither;

import de.kreiscraft.core.module.Module;
import de.kreiscraft.core.module.ModuleContext;
import de.kreiscraft.core.module.ModuleException;
import de.kreiscraft.core.service.ServiceRegistry;
import de.kreiscraft.modules.shatteredcrown.EncounterService;
import java.util.List;
import org.spongepowered.configurate.ConfigurationNode;

public final class WitherModule implements Module {

    private WitherConfig config;
    private WitherListener listener;
    private EncounterService cachedEncounter;

    @Override
    public String id() {
        return "wither";
    }

    @Override
    public List<String> dependsOn() {
        return List.of();
    }

    @Override
    public void enable(ModuleContext ctx) {
        try {
            config = ctx.moduleConfig().get(WitherConfig.class);
        } catch (org.spongepowered.configurate.serialize.SerializationException e) {
            throw new ModuleException("failed to load config for module " + id(), e);
        }
        cachedEncounter = null;
        ServiceRegistry services = ctx.services();
        // ponytail: EncounterService is published at most once; clear cache on enable/disable.
        this.listener = new WitherListener(() -> config, ctx.messages(), ctx.scheduler(), () -> {
            if (cachedEncounter == null) {
                cachedEncounter = services.find(EncounterService.class).orElse(null);
            }
            return cachedEncounter;
        });
        ctx.events().register(listener);
    }

    @Override
    public void disable() {
        cachedEncounter = null;
        if (listener != null) {
            listener.shutdown();
        }
    }

    @Override
    public void onConfigReload(ConfigurationNode moduleConfig) {
        try {
            config = moduleConfig.get(WitherConfig.class);
        } catch (org.spongepowered.configurate.serialize.SerializationException e) {
            throw new ModuleException("failed to reload config for module " + id(), e);
        }
    }
}
