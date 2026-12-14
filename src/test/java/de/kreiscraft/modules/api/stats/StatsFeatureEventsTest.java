package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.event.EventBus;
import io.papermc.paper.advancement.AdvancementDisplay;
import de.kreiscraft.testsupport.MockScheduler;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class StatsFeatureEventsTest {

    private static final UUID ALICE = new UUID(0, 1);

    @TempDir
    Path dir;

    private EventBus events;
    private StatsFeature feature;

    @BeforeEach
    void setUp() {
        Server server = mock(Server.class);
        when(server.getOnlinePlayers()).thenReturn(List.of());
        when(server.getOfflinePlayers()).thenReturn(new org.bukkit.OfflinePlayer[0]);
        events = mock(EventBus.class);
        feature =
                StatsFeature.start(new StatsConfig(true, 0, 0, 0, null, null), dir, server, new MockScheduler(), events,
                        Logger.getLogger("test"), Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        feature.stop();
    }

    private <T extends Listener> T registered(Class<T> type) {
        ArgumentCaptor<Listener> captor = ArgumentCaptor.forClass(Listener.class);
        verify(events, atLeastOnce()).register(captor.capture());
        return captor.getAllValues().stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    @Test
    void anAdvancementFiredOnTheServerReachesTheFeedAndTheLiveListener() throws Exception {
        List<ActivityEvent> live = new java.util.concurrent.CopyOnWriteArrayList<>();
        feature.service().addEventListener(live::add);
        Player alice = mock(Player.class);
        when(alice.getUniqueId()).thenReturn(ALICE);
        when(alice.getName()).thenReturn("Alice");
        feature.store().recordJoin(ALICE, "Alice", 1L);
        AdvancementDisplay display = mock(AdvancementDisplay.class);
        when(display.title()).thenReturn(Component.text("Diamonds!"));
        when(display.frame()).thenReturn(AdvancementDisplay.Frame.TASK);
        Advancement advancement = mock(Advancement.class);
        when(advancement.getKey()).thenReturn(NamespacedKey.minecraft("story/mine_diamond"));
        when(advancement.getDisplay()).thenReturn(display);
        PlayerAdvancementDoneEvent event = mock(PlayerAdvancementDoneEvent.class);
        when(event.getPlayer()).thenReturn(alice);
        when(event.getAdvancement()).thenReturn(advancement);
        Component message = Component.text("Alice has made the advancement");
        when(event.message()).thenReturn(message);

        registered(EventRecorder.class).onAdvancement(event);
        feature.awaitIdle();

        ActivityEventPage page = feature.events().page(new EventQuery(30, null, null, null));
        assertThat(page.events()).singleElement().satisfies(stored -> {
            assertThat(stored.id()).isEqualTo("1");
            assertThat(stored.text()).isEqualTo("has made the advancement Diamonds!");
            assertThat(stored.playerName()).isEqualTo("Alice");
            assertThat(stored.at()).isEqualTo("2026-12-14T10:00:00Z");
        });
        assertThat(live).isEqualTo(page.events());
    }

    @Test
    void theFeedIsUnavailableAfterStop() {
        assertThat(feature.events()).isNotNull();

        feature.stop();

        assertThat(feature.events()).isNull();
    }
}
