package de.kreiscraft.modules.aichat;

import de.kreiscraft.shared.chat.ChatSource;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.time.Instant;
import java.util.function.Supplier;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

public final class AiChatListener implements Listener {

    private static final String USE_PERMISSION = "kreiscraft.ai-chat.use";
    private static final PlainTextComponentSerializer PLAIN_TEXT = PlainTextComponentSerializer.plainText();

    private final Supplier<AiChatConfig> config;
    private final AiChatService service;

    public AiChatListener(Supplier<AiChatConfig> config, AiChatService service) {
        this.config = config;
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (player == null || !player.hasPermission(USE_PERMISSION)) {
            return;
        }

        String trigger = config.get().aiTrigger();
        if (trigger == null || trigger.isBlank()) {
            return;
        }

        String msg = PLAIN_TEXT.serialize(event.message());
        if (msg.contains(trigger)) {
            service.aiRequest(new MinecraftChatMessage(
                    Instant.now(), ChatSource.PLAYER, player.getName(), msg, player.getUniqueId()));
        }
    }
}
