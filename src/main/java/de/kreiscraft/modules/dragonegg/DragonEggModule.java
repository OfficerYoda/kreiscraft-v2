package de.kreiscraft.modules.dragonegg;

import de.kreiscraft.core.config.ConfigService;
import de.kreiscraft.core.module.Module;
import de.kreiscraft.core.module.ModuleContext;
import de.kreiscraft.core.module.ModuleException;
import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.platform.OfflinePlayerDataEditor;
import java.io.IOException;
import java.time.Duration;
import org.bukkit.Server;
import org.bukkit.event.HandlerList;
import org.spongepowered.configurate.ConfigurationNode;

public final class DragonEggModule implements Module {
    private Server server;
    private DragonEggData data;
    private DragonEggTracker tracker;
    private DragonEggListener listener;
    private DragonEggOfflineReturn offlineReturn;
    private Scheduler.Task task;
    private Scheduler.Task buffsTask;
    private DragonEggConfig config;

    @Override
    public String id() {
        return "dragon-egg";
    }

    @Override
    public void enable(ModuleContext ctx) {
        onConfigReload(ctx.moduleConfig());
        server = ctx.plugin().getServer();
        data = new DragonEggData(ctx.plugin().getDataFolder().toPath());
        try {
            data.load();
        } catch (IOException e) {
            throw new ModuleException("failed to load dragon egg Activity Data", e);
        }
        ctx.services().get(ConfigService.class).register(data);
        tracker = new DragonEggTracker(server, data, System::currentTimeMillis, () -> config.pingInterval());
        var compass = new DragonEggCompass(server, tracker, ctx.messages(), System::currentTimeMillis);
        listener = new DragonEggListener(server, tracker, compass, ctx.scheduler());
        offlineReturn = new DragonEggOfflineReturn(server, tracker, data,
                ctx.services().get(OfflinePlayerDataEditor.class), ctx.messages(), System::currentTimeMillis,
                (location, token, egg) -> ctx.services().get(de.kreiscraft.platform.PaperPlatform.class)
                        .saveAndVerifyContainer(location, org.bukkit.NamespacedKey.minecraft("barrel"),
                                java.util.List.of(
                                        new de.kreiscraft.platform.SlottedItem(DragonEggOfflineReturn.DROP_SLOT, egg)),
                                DragonEggOfflineReturn.RETURN_KEY, token),
                () -> config.offlineDropDelay());
        ctx.events().register(offlineReturn);
        ctx.events().register(listener);
        listener.start();
        try {
            for (var player : server.getOnlinePlayers()) {
                offlineReturn.join(player);
            }
        } catch (IOException e) {
            throw new ModuleException("failed to restore online dragon egg carrier", e);
        }
        var buffs = new DragonEggBuffs(tracker);
        buffsTask = ctx.scheduler().runRepeating(Duration.ofSeconds(5), Duration.ofSeconds(5),
                () -> server.getOnlinePlayers().forEach(buffs::update));
        ctx.services().publish(DragonEggTracker.class, tracker);
        server.addRecipe(compass.recipe());
        task = ctx.scheduler().runRepeating(Duration.ofSeconds(5), Duration.ofSeconds(5), () -> {
            boolean refreshed = false;
            try {
                refreshed = processOfflineReturn();
            } finally {
                if (refreshed) {
                    tracker.recordSample();
                } else {
                    tracker.sample();
                }
                server.getOnlinePlayers().forEach(compass::updateInventory);
            }
        });
    }

    private boolean processOfflineReturn() {
        try {
            offlineReturn.tick();
            return true;
        } catch (IOException e) {
            throw new ModuleException("failed to return offline dragon egg; custody retained for recovery", e);
        }
    }

    @Override
    public void onConfigReload(ConfigurationNode moduleConfig) {
        try {
            var loaded = moduleConfig.get(DragonEggConfig.class);
            config = loaded == null ? new DragonEggConfig(null, null) : loaded;
        } catch (org.spongepowered.configurate.serialize.SerializationException e) {
            throw new ModuleException("failed to load dragon egg configuration", e);
        }
    }

    @Override
    public void disable() {
        if (buffsTask != null) {
            buffsTask.cancel();
        }
        if (task != null) {
            task.cancel();
        }
        if (listener != null) {
            listener.stop();
            HandlerList.unregisterAll(listener);
        }
        if (offlineReturn != null) {
            HandlerList.unregisterAll(offlineReturn);
            try {
                for (var player : server.getOnlinePlayers()) {
                    offlineReturn.quit(player);
                }
            } catch (IOException e) {
                throw new ModuleException("failed to persist shutdown dragon egg carrier", e);
            }
        }
        if (server != null) {
            server.removeRecipe(DragonEggCompass.KEY);
        }
        if (tracker != null) {
            tracker.refresh();
        }
        if (data != null && data.get() != null) {
            try {
                data.flushIfDirty();
            } catch (IOException e) {
                throw new ModuleException("failed to save dragon egg Activity Data", e);
            }
        }
    }
}
