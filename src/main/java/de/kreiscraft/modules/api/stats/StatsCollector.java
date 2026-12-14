package de.kreiscraft.modules.api.stats;

import java.time.Clock;
import java.util.Map;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * The only stats class that reads vanilla statistics from Bukkit. Everything is read on the main
 * thread and handed to {@link StatsService} as plain values, which writes off-thread.
 */
public final class StatsCollector implements Listener {

    private static final double TICKS_PER_SECOND = 20.0;

    private final StatsService service;
    private final Clock clock;

    public StatsCollector(StatsService service, Clock clock) {
        this.service = service;
        this.clock = clock;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        playerOnline(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        service.playerQuit(player.getUniqueId(), player.getName(), firstJoinedAt(player), read(player));
    }

    /** Records a player who is online now (join, or already online when the feature starts). */
    public void playerOnline(Player player) {
        service.playerJoined(player.getUniqueId(), player.getName(), firstJoinedAt(player));
    }

    /**
     * Reads one player's statistics in API units. Extension point: later tickets add the remaining
     * stat keys, distance modes and favourites here.
     */
    public StatsReading read(OfflinePlayer player) {
        return StatsReading.of(Map.of(
                StatKeys.PLAYTIME_SECONDS, player.getStatistic(Statistic.PLAY_ONE_MINUTE) / TICKS_PER_SECOND,
                StatKeys.DEATHS, (double) player.getStatistic(Statistic.DEATHS)));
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
