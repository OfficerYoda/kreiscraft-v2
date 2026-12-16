package de.kreiscraft.modules.spawn;

import de.kreiscraft.core.event.PriorityListener;
import io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * Sends players to the exact configured spawn location instead of vanilla's world-spawn placement,
 * which scatters them and puts them on the highest block: first-time joiners, and players who
 * respawn without a bed or respawn anchor.
 *
 * <p>The join event runs off the main thread, so it only reads {@link SpawnService#spawnLocation()}.
 */
public final class SpawnPointListener implements PriorityListener {

    private final SpawnService service;

    public SpawnPointListener(SpawnService service) {
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFirstJoin(AsyncPlayerSpawnLocationEvent event) {
        if (!event.isNewPlayer()) {
            return;
        }
        Location spawn = service.spawnLocation().orElse(null);
        if (spawn != null && spawn.getWorld() != null) {
            event.setSpawnLocation(spawn);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        if (event.isBedSpawn() || event.isAnchorSpawn()) {
            return;
        }
        Location spawn = service.spawnLocation().orElse(null);
        if (spawn != null && spawn.getWorld() != null) {
            event.setRespawnLocation(spawn);
        }
    }
}
