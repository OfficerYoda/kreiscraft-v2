package de.kreiscraft.modules.tablist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.message.PlaceholderResolver;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Server;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TablistUpdaterTest {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final UUID ALICE_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BOB_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Mock
    private Server server;

    @Mock
    private PlaceholderResolver resolver;

    @Mock
    private Player alice;

    @Mock
    private Player bob;

    private static final String HEADER_TPL = "<gradient:#5555ff:#55ffff>Kreiscraft</gradient>";
    private static final String FOOTER_TPL = "TPS: %tps% | Players: %server_players%";

    private static TablistConfig cfg(String header, String footer) {
        return new TablistConfig(null, header, footer);
    }

    @SuppressWarnings("unchecked")
    private void stubTwoPlayers() {
        when(server.getOnlinePlayers()).thenReturn((Collection) List.of(alice, bob));
        when(alice.getUniqueId()).thenReturn(ALICE_ID);
        when(bob.getUniqueId()).thenReturn(BOB_ID);
    }

    @Test
    void tick_callsSendPlayerListHeaderAndFooter_onEachOnlinePlayerExactlyOnce() {
        stubTwoPlayers();
        when(resolver.resolveString(eq(FOOTER_TPL), isNull())).thenReturn("TPS: 20.00 | Players: 2");
        TablistUpdater updater = new TablistUpdater(server, resolver, () -> cfg(HEADER_TPL, FOOTER_TPL));

        updater.tick();

        verify(alice, times(1)).sendPlayerListHeaderAndFooter(any(), any());
        verify(bob, times(1)).sendPlayerListHeaderAndFooter(any(), any());
    }

    @Test
    void tick_globalOnlyTemplates_resolveOnceAndReuseParsedComponentsAcrossPlayers() {
        stubTwoPlayers();
        when(resolver.resolveString(eq(FOOTER_TPL), isNull())).thenReturn("TPS: 20.00 | Players: 2");
        TablistUpdater updater = new TablistUpdater(server, resolver, () -> cfg(HEADER_TPL, FOOTER_TPL));

        updater.tick();

        verify(resolver, never()).resolveString(eq(HEADER_TPL), any());
        verify(resolver, times(1)).resolveString(FOOTER_TPL, null);
        verify(resolver, never()).resolveString(any(), eq(alice));
        verify(resolver, never()).resolveString(any(), eq(bob));

        ArgumentCaptor<Component> aliceHeader = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> aliceFooter = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> bobHeader = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> bobFooter = ArgumentCaptor.forClass(Component.class);
        verify(alice).sendPlayerListHeaderAndFooter(aliceHeader.capture(), aliceFooter.capture());
        verify(bob).sendPlayerListHeaderAndFooter(bobHeader.capture(), bobFooter.capture());

        assertThat(aliceHeader.getValue()).isSameAs(bobHeader.getValue());
        assertThat(aliceFooter.getValue()).isSameAs(bobFooter.getValue());
        assertThat(MM.serialize(aliceHeader.getValue())).isEqualTo(MM.serialize(MM.deserialize(HEADER_TPL)));
        assertThat(aliceFooter.getValue()).isEqualTo(MM.deserialize("TPS: 20.00 | Players: 2"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void tick_withNoOnlinePlayers_returnsEarlyWithoutResolvingOrSending() {
        when(server.getOnlinePlayers()).thenReturn((Collection) List.of());
        TablistUpdater updater = new TablistUpdater(server, resolver, () -> cfg(HEADER_TPL, FOOTER_TPL));

        updater.tick();

        verifyNoInteractions(resolver, alice, bob);
    }

    @Test
    void templates_updatesAreReflectedOnNextTick() {
        stubTwoPlayers();
        when(resolver.resolveString(eq(FOOTER_TPL), isNull())).thenReturn("TPS: 20.00 | Players: 2");
        AtomicReference<TablistConfig> holder = new AtomicReference<>(cfg(HEADER_TPL, FOOTER_TPL));
        TablistUpdater updater = new TablistUpdater(server, resolver, holder::get);

        updater.tick();

        String newHeader = "<bold>New Header</bold>";
        String newFooter = "new footer";
        holder.set(cfg(newHeader, newFooter));

        updater.tick();

        verify(alice).sendPlayerListHeaderAndFooter(
                MM.deserialize(newHeader), MM.deserialize(newFooter));
        verify(bob).sendPlayerListHeaderAndFooter(
                MM.deserialize(newHeader), MM.deserialize(newFooter));
    }

    @Test
    void sendTo_resolvesAndSendsToTheGivenPlayerOnly() {
        when(alice.getUniqueId()).thenReturn(ALICE_ID);
        when(resolver.resolveString(eq(FOOTER_TPL), eq(alice))).thenReturn("footer");
        TablistUpdater updater = new TablistUpdater(server, resolver, () -> cfg(HEADER_TPL, FOOTER_TPL));

        updater.sendTo(alice);

        ArgumentCaptor<Component> header = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> footer = ArgumentCaptor.forClass(Component.class);
        verify(alice, times(1)).sendPlayerListHeaderAndFooter(header.capture(), footer.capture());
        assertThat(MM.serialize(header.getValue())).isEqualTo(MM.serialize(MM.deserialize(HEADER_TPL)));
        assertThat(footer.getValue()).isEqualTo(MM.deserialize("footer"));
        verify(bob, never()).sendPlayerListHeaderAndFooter(any(), any());
        verify(resolver, never()).resolveString(eq(HEADER_TPL), any());
        verify(resolver, times(1)).resolveString(FOOTER_TPL, alice);
    }

    @Test
    void tick_mixedDefaultTemplates_matchesSinglePassOutputAndResolvesGlobalsOnce() {
        stubTwoPlayers();
        when(server.getTPS()).thenReturn(new double[] {19.75});
        when(alice.getPing()).thenReturn(21);
        when(alice.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(3661 * 20);
        when(bob.getPing()).thenReturn(88);
        when(bob.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(125 * 20);

        ZoneId zone = ZoneId.of("Europe/Berlin");
        PlaceholderResolver realResolver = new PlaceholderResolver(
                server, zone, Clock.fixed(Instant.parse("2026-01-01T11:34:56Z"), zone));
        TablistConfig defaults = new TablistConfig(null, null, null);
        TablistUpdater updater = new TablistUpdater(server, realResolver, () -> defaults);

        updater.tick();

        // TPS is a global placeholder and must be queried only once for both players.
        verify(server, times(1)).getTPS();

        ArgumentCaptor<Component> aliceHeader = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> aliceFooter = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> bobHeader = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> bobFooter = ArgumentCaptor.forClass(Component.class);
        verify(alice).sendPlayerListHeaderAndFooter(aliceHeader.capture(), aliceFooter.capture());
        verify(bob).sendPlayerListHeaderAndFooter(bobHeader.capture(), bobFooter.capture());

        assertThat(aliceHeader.getValue())
                .isEqualTo(MM.deserialize(realResolver.resolveString(defaults.headerTemplate(), alice)));
        assertThat(aliceFooter.getValue())
                .isEqualTo(MM.deserialize(realResolver.resolveString(defaults.footerTemplate(), alice)));
        assertThat(bobHeader.getValue())
                .isEqualTo(MM.deserialize(realResolver.resolveString(defaults.headerTemplate(), bob)));
        assertThat(bobFooter.getValue())
                .isEqualTo(MM.deserialize(realResolver.resolveString(defaults.footerTemplate(), bob)));
    }

    @Test
    void tick_skipsUnchangedUpdatesAndResendsOnlyWhenHeaderOrFooterChanges() {
        stubTwoPlayers();
        when(server.getTPS()).thenReturn(new double[] {20.0});
        when(alice.getPing()).thenReturn(30);
        when(alice.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(60 * 20);
        when(bob.getPing()).thenReturn(45);
        when(bob.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(120 * 20);

        ZoneId zone = ZoneId.of("Europe/Berlin");
        PlaceholderResolver realResolver = new PlaceholderResolver(
                server, zone, Clock.fixed(Instant.parse("2026-01-01T11:34:56Z"), zone));
        TablistConfig defaults = new TablistConfig(null, null, null);
        TablistUpdater updater = new TablistUpdater(server, realResolver, () -> defaults);

        // Initial tick sends to both players.
        updater.tick();
        verify(alice, times(1)).sendPlayerListHeaderAndFooter(any(), any());
        verify(bob, times(1)).sendPlayerListHeaderAndFooter(any(), any());

        // Nothing changed -> skip both packets completely.
        updater.tick();
        verify(alice, times(1)).sendPlayerListHeaderAndFooter(any(), any());
        verify(bob, times(1)).sendPlayerListHeaderAndFooter(any(), any());

        // Only alice's ping changes -> only alice receives an update, reusing her cached header.
        when(alice.getPing()).thenReturn(35);
        updater.tick();
        verify(alice, times(2)).sendPlayerListHeaderAndFooter(any(), any());
        verify(bob, times(1)).sendPlayerListHeaderAndFooter(any(), any());

        // Only alice's playtime changes -> only alice receives an update, reusing her cached footer.
        when(alice.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(61 * 20);
        updater.tick();

        ArgumentCaptor<Component> headers = ArgumentCaptor.forClass(Component.class);
        ArgumentCaptor<Component> footers = ArgumentCaptor.forClass(Component.class);
        verify(alice, times(3)).sendPlayerListHeaderAndFooter(headers.capture(), footers.capture());
        verify(bob, times(1)).sendPlayerListHeaderAndFooter(any(), any());

        // Tick 1 and Tick 3 had the same header for alice; Tick 3 and Tick 4 had the same footer.
        assertThat(headers.getAllValues().get(0)).isSameAs(headers.getAllValues().get(1));
        assertThat(footers.getAllValues().get(1)).isSameAs(footers.getAllValues().get(2));
    }

    @Test
    @SuppressWarnings("unchecked")
    void quitAndRejoin_clearsCacheAndSendsImmediatelyOnRejoin() {
        when(alice.getUniqueId()).thenReturn(ALICE_ID);
        when(server.getOnlinePlayers()).thenReturn((Collection) List.of(alice));
        TablistUpdater updater =
                new TablistUpdater(server, resolver, () -> cfg("<blue>Header", "<gray>Footer"));
        TablistListener listener = new TablistListener(updater);

        listener.onJoin(new PlayerJoinEvent(alice, Component.empty()));
        verify(alice, times(1)).sendPlayerListHeaderAndFooter(any(), any());

        // Subsequent tick with identical presentation is skipped.
        updater.tick();
        verify(alice, times(1)).sendPlayerListHeaderAndFooter(any(), any());

        // Quit evicts alice's cache entry, so rejoining immediately sends again.
        listener.onQuit(new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        listener.onJoin(new PlayerJoinEvent(alice, Component.empty()));
        verify(alice, times(2)).sendPlayerListHeaderAndFooter(any(), any());

        // Eviction also causes a subsequent tick (without rejoin sendTo) to re-send.
        listener.onQuit(new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        updater.tick();
        verify(alice, times(3)).sendPlayerListHeaderAndFooter(any(), any());
    }
}
