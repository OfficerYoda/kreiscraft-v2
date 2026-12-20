package de.kreiscraft.modules.aichat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.kreiscraft.shared.chat.ChatSource;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.UUID;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AiChatListenerTest {

    private static final Supplier<AiChatConfig> DEFAULT_CONFIG =
            () -> new AiChatConfig("key", "model", "prompt", "response", "@claude", 20, null);

    @Test
    void nonPermittedPlayer_shortCircuitsBeforeReadingOrSerializingMessage() {
        AiChatService service = mock(AiChatService.class);
        Player player = mock(Player.class);
        when(player.hasPermission("kreiscraft.ai-chat.use")).thenReturn(false);
        AsyncChatEvent event = mock(AsyncChatEvent.class);
        when(event.getPlayer()).thenReturn(player);

        new AiChatListener(DEFAULT_CONFIG, service).onChat(event);

        verify(event, never()).message();
        verify(service, never()).aiRequest(any());
    }

    @Test
    void permittedPlayerWithTrigger_forwardsAiRequest() {
        AiChatService service = mock(AiChatService.class);
        Player player = mock(Player.class);
        UUID playerId = UUID.randomUUID();
        when(player.hasPermission("kreiscraft.ai-chat.use")).thenReturn(true);
        when(player.getName()).thenReturn("Alice");
        when(player.getUniqueId()).thenReturn(playerId);
        AsyncChatEvent event = mock(AsyncChatEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.message()).thenReturn(Component.text("hey @claude what is up"));

        new AiChatListener(DEFAULT_CONFIG, service).onChat(event);

        ArgumentCaptor<MinecraftChatMessage> captor = ArgumentCaptor.forClass(MinecraftChatMessage.class);
        verify(service).aiRequest(captor.capture());
        MinecraftChatMessage request = captor.getValue();
        assertThat(request.source()).isEqualTo(ChatSource.PLAYER);
        assertThat(request.senderName()).isEqualTo("Alice");
        assertThat(request.senderId()).isEqualTo(playerId);
        assertThat(request.content()).isEqualTo("hey @claude what is up");
    }

    @Test
    void permittedPlayerWithoutTrigger_ignoresMessage() {
        AiChatService service = mock(AiChatService.class);
        Player player = mock(Player.class);
        when(player.hasPermission("kreiscraft.ai-chat.use")).thenReturn(true);
        AsyncChatEvent event = mock(AsyncChatEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.message()).thenReturn(Component.text("just chatting"));

        new AiChatListener(DEFAULT_CONFIG, service).onChat(event);

        verify(service, never()).aiRequest(any());
    }
}
