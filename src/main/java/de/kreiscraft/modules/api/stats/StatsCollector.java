package de.kreiscraft.modules.api.stats;

import java.time.Clock;
import java.util.Map;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * The only stats class that reads vanilla statistics from Bukkit. Everything is read on the main
 * thread and handed to {@link StatsService} as plain values, which writes off-thread.
 */
public final class StatsCollector implements Listener {

    private final StatsService service;
    private final Clock clock;
    private final BukkitStatReader reader;
    private volatile boolean paused;

    public StatsCollector(StatsService service, Clock clock, StatsConfig config, Server server) {
        this.service = service;
        this.clock = clock;
        this.reader = new BukkitStatReader(server, config);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        playerOnline(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        StatsReading reading = paused ? StatsReading.of(Map.of()) : read(player);
        service.playerQuit(player.getUniqueId(), player.getName(), firstJoinedAt(player), reading);
    }

    /**
     * While paused (a stats reset is running) quits store no statistics and breeding is not
     * counted, so nothing stale is written behind the reset.
     */
    public void pause() {
        paused = true;
    }

    public void resume() {
        paused = false;
    }

    /** Records a player who is online now (join, or already online when the feature starts). */
    public void playerOnline(Player player) {
        service.playerJoined(player.getUniqueId(), player.getName(), firstJoinedAt(player));
    }

    /** Reads one player's statistics in API units. */
    public StatsReading read(OfflinePlayer player) {
        return reader.read(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        if (!paused && event.getBreeder() instanceof Player breeder) {
            service.animalBred(breeder.getUniqueId(), event.getEntityType().getKey().toString());
        }
    }

    /**
     * Reads a known player, online or not, for a sweep or the online refresh. Returns {@code null}
     * for someone who never played or has no name. Never returns a {@code lastSeenAt} for online
     * players, so they are created as online.
     */
    PlayerRefresh refresh(OfflinePlayer player) {
        String name = player.getName();
        if (name == null || !player.hasPlayedBefore()) {
            return null;
        }
        Long lastSeenAt = null;
        if (!player.isOnline()) {
            long lastSeen = player.getLastSeen();
            lastSeenAt = lastSeen > 0 ? lastSeen : clock.millis();
        }
        return new PlayerRefresh(player.getUniqueId(), name, firstJoinedAt(player), lastSeenAt, read(player));
    }

    private long firstJoinedAt(OfflinePlayer player) {
        long firstPlayed = player.getFirstPlayed();
        return firstPlayed > 0 ? firstPlayed : clock.millis();
    }
}
