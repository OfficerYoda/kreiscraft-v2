package de.kreiscraft.modules.motd;

import de.kreiscraft.core.module.Module;
import de.kreiscraft.core.module.ModuleContext;
import de.kreiscraft.core.module.ModuleException;
import java.util.random.RandomGenerator;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.serialize.SerializationException;

public final class MotdModule implements Module {

    // Read on Netty threads during server-list pings.
    private volatile MotdConfig config;

    @Override
    public String id() {
        return "motd";
    }

    @Override
    public void enable(ModuleContext ctx) {
        this.config = load(ctx.moduleConfig());
        ctx.events().register(new MotdListener(() -> this.config, RandomGenerator.getDefault()));
    }

    @Override
    public void disable() {}

    @Override
    public void onConfigReload(ConfigurationNode moduleConfig) {
        this.config = load(moduleConfig);
    }

    private MotdConfig load(ConfigurationNode node) {
        try {
            MotdConfig loaded = node.get(MotdConfig.class);
            return loaded == null ? new MotdConfig(null) : loaded;
        } catch (SerializationException e) {
            throw new ModuleException("failed to load config for module " + id(), e);
        }
    }
}
