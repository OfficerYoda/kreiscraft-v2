package de.kreiscraft.modules.api.stats;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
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
        if (paused) {
            service.playerQuit(player.getUniqueId(), player.getName(), firstJoinedAt(player),
                    StatsReading.of(Map.of()));
            return;
        }
        BukkitStatReader.RawReading raw = reader.readRaw(player);
        service.playerQuit(player.getUniqueId(), player.getName(), firstJoinedAt(player), raw.raw(), raw.mapper());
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

    /** Lightweight metadata captured on the main thread so offline stats JSON can be read off-thread. */
    record OfflineMetadata(UUID uuid, String name, long firstJoinedAt, long lastSeenAt) {
    }

    /** Captures the immutable schema needed for off-thread offline file reads. Call on the main thread. */
    BukkitStatReader.OfflineSchema offlineSchema() {
        return reader.offlineSchema();
    }

    /**
     * Extracts metadata of an offline player without calling {@code OfflinePlayer#getStatistic}.
     * Returns {@code null} for someone who never played or has no name. Call on the main thread.
     */
    OfflineMetadata offlineMetadata(OfflinePlayer player) {
        String name = player.getName();
        if (name == null || !player.hasPlayedBefore()) {
            return null;
        }
        long firstPlayed = player.getFirstPlayed();
        long now = 0L;
        if (firstPlayed <= 0) {
            now = clock.millis();
            firstPlayed = now;
        }
        long lastSeen = player.getLastSeen();
        long lastSeenAt = lastSeen > 0 ? lastSeen : (now > 0 ? now : clock.millis());
        return new OfflineMetadata(player.getUniqueId(), name, firstPlayed, lastSeenAt);
    }

    /**
     * Reads a known player, online or not, for a sweep or the online refresh. Returns {@code null}
     * for someone who never played or has no name. Never returns a {@code lastSeenAt} for online
     * players, so they are created as online. Mapping to {@link StatsReading} happens off-thread in
     * {@link StatsService}.
     */
    StatsService.RawPlayerRefresh refresh(OfflinePlayer player) {
        String name = player.getName();
        if (name == null) {
            return null;
        }
        boolean online = player.isOnline();
        if (!online && !player.hasPlayedBefore()) {
            return null;
        }
        long firstPlayed = player.getFirstPlayed();
        long now = 0L;
        if (firstPlayed <= 0) {
            now = clock.millis();
            firstPlayed = now;
        }
        Long lastSeenAt = null;
        if (!online) {
            long lastSeen = player.getLastSeen();
            lastSeenAt = lastSeen > 0 ? lastSeen : (now > 0 ? now : clock.millis());
        }
        BukkitStatReader.RawReading raw = reader.readRaw(player);
        return new StatsService.RawPlayerRefresh(player.getUniqueId(), name, firstPlayed, lastSeenAt, raw.raw(),
                raw.mapper());
    }

    private long firstJoinedAt(OfflinePlayer player) {
        long firstPlayed = player.getFirstPlayed();
        return firstPlayed > 0 ? firstPlayed : clock.millis();
    }
}
