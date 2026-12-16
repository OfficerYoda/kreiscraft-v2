package de.kreiscraft.modules.api;

import de.kreiscraft.core.message.MessageService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Supplier;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/** Sends the required Kreiscraft resource pack to every joining player. */
public final class ResourcePackListener implements Listener {

    // A stable id lets the client swap an older version of this pack instead of stacking packs.
    private static final UUID ID =
            UUID.nameUUIDFromBytes("kreiscraft:resource-pack".getBytes(StandardCharsets.UTF_8));

    private final ResourcePack pack;
    private final Supplier<URI> url;
    private final MessageService messages;

    /** @param url the current pack URL, or {@code null} to send nothing */
    public ResourcePackListener(ResourcePack pack, Supplier<URI> url, MessageService messages) {
        this.pack = pack;
        this.url = url;
        this.messages = messages;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        URI uri = url.get();
        if (uri == null) {
            return;
        }
        Player player = event.getPlayer();
        player.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(ID, uri, pack.sha1()))
                .required(true)
                .prompt(messages.renderFor(player, "api.resource-pack-prompt"))
                .build());
    }
}
