package de.kreiscraft.modules.status;

import de.kreiscraft.core.event.PriorityListener;
import de.kreiscraft.core.message.MessageService;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

public final class StatusListener implements PriorityListener {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private final StatusService service;
    private final Server server;
    private final Supplier<StatusConfig> config;
    private final MessageService messages;

    public StatusListener(StatusService service, Server server, Supplier<StatusConfig> config,
            MessageService messages) {
        this.service = service;
        this.server = server;
        this.config = config;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent event) {
        Player joiner = event.getPlayer();
        Scoreboard joinerBoard = joiner.getScoreboard();
        Set<Scoreboard> viewerBoards = Collections.newSetFromMap(new IdentityHashMap<>());
        Status joinerStatus = null;
        // The joiner's fresh scoreboard needs every online player's representation, and every
        // online player's identity is refreshed so a later join cannot leave a stale name.
        for (Player subject : server.getOnlinePlayers()) {
            viewerBoards.add(subject.getScoreboard());
            Status status = service.get(subject.getUniqueId());
            if (subject.getUniqueId().equals(joiner.getUniqueId())) {
                joinerStatus = status;
            }
            applyIdentity(subject, status);
            applyStatusToScoreboard(subject, status, joinerBoard);
        }
        // Every other existing scoreboard needs the joining player's representation.
        if (joinerStatus != null) {
            viewerBoards.remove(joinerBoard);
        } else {
            joinerStatus = service.get(joiner.getUniqueId());
        }
        applyStatusToScoreboards(joiner, joinerStatus, viewerBoards);
        if (event.joinMessage() != null) {
            event.joinMessage(render(config.get().joinFormat(), joiner, joinerStatus));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent event) {
        if (event.quitMessage() != null) {
            Player player = event.getPlayer();
            event.quitMessage(render(config.get().leaveFormat(), player, service.get(player.getUniqueId())));
        }
    }

    private Component render(String format, Player player, Status status) {
        return MINI_MESSAGE.deserialize(format
                .replace("<player-prefix>", status.spacedPrefix())
                .replace("<player-suffix>", status.spacedSuffix()),
                Placeholder.component("kc-prefix", messages.render("prefix")),
                Placeholder.unparsed("name-colored", player.getName()));
    }

    @EventHandler
    public void onStatusChanged(StatusChangedEvent event) {
        Player player = server.getPlayer(event.playerId());
        if (player == null) {
            return;
        }
        Status status = service.get(player.getUniqueId());
        applyIdentity(player, status);
        applyStatusToScoreboards(player, status, uniqueScoreboards(server.getOnlinePlayers()));
    }

    /**
     * Applies the status prefix, coloured name, and suffix to the surfaces that are global to the
     * player rather than per-viewer: the Bukkit display name and the tab-list (player list) name.
     * A custom list name replaces the client's scoreboard-team formatting, so it must include
     * the full status too. Teams still format the overhead nametag.
     */
    private static void applyIdentity(Player player, Status status) {
        Component name = status.displayName(player.getName());
        if (!name.equals(player.displayName())) {
            player.displayName(name);
        }
        if (!name.equals(player.playerListName())) {
            player.playerListName(name);
        }
    }

    private static Set<Scoreboard> uniqueScoreboards(Collection<? extends Player> players) {
        Set<Scoreboard> scoreboards = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Player viewer : players) {
            scoreboards.add(viewer.getScoreboard());
        }
        return scoreboards;
    }

    private static void applyStatusToScoreboard(Player subject, Status status, Scoreboard scoreboard) {
        applyTeam(
                scoreboard,
                teamName(subject),
                subject.getName(),
                status.prefixComponent(),
                status.suffixComponent(),
                status.namedColor());
    }

    private static void applyStatusToScoreboards(
            Player subject, Status status, Collection<Scoreboard> scoreboards) {
        if (scoreboards.isEmpty()) {
            return;
        }
        String teamName = teamName(subject);
        String entry = subject.getName();
        Component prefix = status.prefixComponent();
        Component suffix = status.suffixComponent();
        NamedTextColor color = status.namedColor();
        for (Scoreboard scoreboard : scoreboards) {
            applyTeam(scoreboard, teamName, entry, prefix, suffix, color);
        }
    }

    private static void applyTeam(
            Scoreboard scoreboard,
            String teamName,
            String entry,
            Component prefix,
            Component suffix,
            NamedTextColor color) {
        Team team = scoreboard.getTeam(teamName);
        if (team == null) {
            team = scoreboard.registerNewTeam(teamName);
        }
        if (!prefix.equals(team.prefix())) {
            team.prefix(prefix);
        }
        if (!suffix.equals(team.suffix())) {
            team.suffix(suffix);
        }
        if (!team.hasColor() || !color.equals(team.color())) {
            team.color(color);
        }
        if (!team.hasEntry(entry)) {
            team.addEntry(entry);
        }
    }

    private static String teamName(Player subject) {
        return "kc_" + subject.getUniqueId().toString().substring(0, 8);
    }

}
