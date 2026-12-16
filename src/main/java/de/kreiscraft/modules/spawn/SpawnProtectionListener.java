package de.kreiscraft.modules.spawn;

import de.kreiscraft.core.event.PriorityListener;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageEvent;

/**
 * Makes players inside the Glide Zone immune to all damage. The {@code /kill} command
 * ({@link EntityDamageEvent.DamageCause#KILL}) is the only exception so operators can still
 * remove a player.
 */
public final class SpawnProtectionListener implements PriorityListener {

    private final SpawnService service;

    public SpawnProtectionListener(SpawnService service) {
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (event.getCause() == EntityDamageEvent.DamageCause.KILL) {
            return;
        }
        if (service.isInGlideZone(player)) {
            event.setCancelled(true);
        }
    }
}
