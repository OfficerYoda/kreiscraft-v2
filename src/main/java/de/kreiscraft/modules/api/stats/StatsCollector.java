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
    public StatsReading read(Player player) {
        return StatsReading.of(Map.of(
                StatKeys.PLAYTIME_SECONDS, player.getStatistic(Statistic.PLAY_ONE_MINUTE) / TICKS_PER_SECOND,
                StatKeys.DEATHS, (double) player.getStatistic(Statistic.DEATHS)));
    }

    private long firstJoinedAt(OfflinePlayer player) {
        long firstPlayed = player.getFirstPlayed();
        return firstPlayed > 0 ? firstPlayed : clock.millis();
    }
}
