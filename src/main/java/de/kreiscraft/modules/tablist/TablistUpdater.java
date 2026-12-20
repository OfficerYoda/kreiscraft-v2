package de.kreiscraft.modules.tablist;

import de.kreiscraft.core.message.PlaceholderResolver;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Server;
import org.bukkit.entity.Player;

/**
 * Holds the shared repeating-task logic for updating the player-list header and footer.
 * One instance is scheduled once; it iterates all online players on each tick. The templates are
 * read live through the supplied {@link Supplier}, so a config reload takes effect on the next tick
 * without rescheduling.
 */
public final class TablistUpdater {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Server server;
    private final PlaceholderResolver resolver;
    private final Supplier<TablistConfig> config;
    private final Map<UUID, CachedPresentation> cache = new HashMap<>();

    private record CachedPresentation(
            String headerRaw, Component header, String footerRaw, Component footer) {
    }

    public TablistUpdater(Server server, PlaceholderResolver resolver, Supplier<TablistConfig> config) {
        this.server = server;
        this.resolver = resolver;
        this.config = config;
    }

    /**
     * Called by the scheduler on each interval. Pre-resolves global placeholders once per tick and
     * sends updated header/footer components only to players whose resolved text changed.
     */
    public void tick() {
        Collection<? extends Player> players = server.getOnlinePlayers();
        if (players.isEmpty()) {
            return;
        }

        TablistConfig cfg = config.get();
        String globalHeader = resolveGlobal(cfg.headerTemplate());
        String globalFooter = resolveGlobal(cfg.footerTemplate());
        boolean headerHasPlayerTokens = globalHeader.indexOf('%') >= 0;
        boolean footerHasPlayerTokens = globalFooter.indexOf('%') >= 0;
        Component sharedHeader = null;
        Component sharedFooter = null;

        for (Player player : players) {
            String headerRaw = headerHasPlayerTokens
                    ? resolver.resolveString(globalHeader, player)
                    : globalHeader;
            String footerRaw = footerHasPlayerTokens
                    ? resolver.resolveString(globalFooter, player)
                    : globalFooter;

            UUID uuid = player.getUniqueId();
            CachedPresentation prev = uuid == null ? null : cache.get(uuid);
            if (prev != null
                    && prev.headerRaw().equals(headerRaw)
                    && prev.footerRaw().equals(footerRaw)) {
                continue;
            }

            Component header;
            if (prev != null && prev.headerRaw().equals(headerRaw)) {
                header = prev.header();
            } else if (!headerHasPlayerTokens) {
                if (sharedHeader == null) {
                    sharedHeader = MM.deserialize(globalHeader);
                }
                header = sharedHeader;
            } else {
                header = MM.deserialize(headerRaw);
            }

            Component footer;
            if (prev != null && prev.footerRaw().equals(footerRaw)) {
                footer = prev.footer();
            } else if (!footerHasPlayerTokens) {
                if (sharedFooter == null) {
                    sharedFooter = MM.deserialize(globalFooter);
                }
                footer = sharedFooter;
            } else {
                footer = MM.deserialize(footerRaw);
            }

            player.sendPlayerListHeaderAndFooter(header, footer);
            if (uuid != null) {
                cache.put(uuid, new CachedPresentation(headerRaw, header, footerRaw, footer));
            }
        }
    }

    /**
     * Resolves and sends the header/footer to a single player immediately. Used to give a joining
     * player the correct presentation right away instead of waiting for the next interval.
     */
    public void sendTo(Player player) {
        TablistConfig cfg = config.get();
        String headerRaw = resolveForPlayer(cfg.headerTemplate(), player);
        String footerRaw = resolveForPlayer(cfg.footerTemplate(), player);
        Component header = MM.deserialize(headerRaw);
        Component footer = MM.deserialize(footerRaw);
        player.sendPlayerListHeaderAndFooter(header, footer);
        UUID uuid = player.getUniqueId();
        if (uuid != null) {
            cache.put(uuid, new CachedPresentation(headerRaw, header, footerRaw, footer));
        }
    }

    /**
     * Removes a single player's cached tab-list state (for example on quit).
     */
    public void clear(UUID playerId) {
        if (playerId != null) {
            cache.remove(playerId);
        }
    }

    /**
     * Clears all cached tab-list state (for example on module disable).
     */
    public void clear() {
        cache.clear();
    }

    private String resolveGlobal(String template) {
        if (template.indexOf('%') < 0) {
            return template;
        }
        return resolver.resolveString(template, null);
    }

    private String resolveForPlayer(String template, Player player) {
        if (template.indexOf('%') < 0) {
            return template;
        }
        return resolver.resolveString(template, player);
    }
}
