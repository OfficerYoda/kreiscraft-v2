package de.kreiscraft.modules.bedrock;

import de.kreiscraft.core.event.PriorityListener;
import de.kreiscraft.core.scheduler.Scheduler;
import java.util.UUID;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

/**
 * Listens for {@link AsyncPlayerPreLoginEvent} and records Bedrock players.
 *
 * <p>Because {@code AsyncPlayerPreLoginEvent} fires off the main thread, the
 * {@link BedrockService#handleLogin} call is dispatched to the main thread via
 * {@link Scheduler#runOnMain} as required by the threading rules.
 */
public final class BedrockListener implements PriorityListener {

    private final BedrockService service;
    private final Scheduler scheduler;

    public BedrockListener(BedrockService service, Scheduler scheduler) {
        this.service = service;
        this.scheduler = scheduler;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        String name = event.getName();
        if (!service.isBedrock(name)) {
            return;
        }
        UUID uuid = event.getUniqueId();
        scheduler.runOnMain(() -> service.handleLogin(name, uuid));
    }
}
