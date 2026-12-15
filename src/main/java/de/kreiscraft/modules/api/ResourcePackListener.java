package de.kreiscraft.modules.api;

import de.kreiscraft.core.message.MessageService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/** Sends the required Kreiscraft resource pack to every joining player. */
public final class ResourcePackListener implements Listener {

    private final ResourcePackInfo info;
    private final MessageService messages;

    public ResourcePackListener(ResourcePack pack, URI url, MessageService messages) {
        // A stable id lets the client swap an older version of this pack instead of stacking packs.
        UUID id = UUID.nameUUIDFromBytes("kreiscraft:resource-pack".getBytes(StandardCharsets.UTF_8));
        this.info = ResourcePackInfo.resourcePackInfo(id, url, pack.sha1());
        this.messages = messages;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        player.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(info)
                .required(true)
                .prompt(messages.renderFor(player, "api.resource-pack-prompt"))
                .build());
    }
}
