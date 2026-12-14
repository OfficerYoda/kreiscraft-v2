package de.kreiscraft.modules.api.stats;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;

/** Reads the server's ban list. Main thread only; the result is plain uuids for {@link StatsService}. */
final class BukkitBanList {

    private BukkitBanList() {}

    /** Uuids of every player banned right now; bans that already ran out are left out. */
    static Set<UUID> read(Server server) {
        Set<OfflinePlayer> banned = server.getBannedPlayers();
        Set<UUID> uuids = new HashSet<>();
        if (banned != null) {
            for (OfflinePlayer player : banned) {
                if (player.isBanned()) {
                    uuids.add(player.getUniqueId());
                }
            }
        }
        return uuids;
    }
}
