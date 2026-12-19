package de.kreiscraft.modules.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.message.MessageService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StatusListenerTest {

    /** Non-default color, distinct from {@link Status#defaults()} (gray). */
    private static final int GOLD = 0xFFAA00;

    @Mock
    private StatusService service;

    @Mock
    private MessageService messages;

    private StatusConfig config;

    private ServerMock server;
    private PluginMock plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        lenient().when(service.get(any(UUID.class))).thenReturn(Status.defaults());
        lenient().when(messages.render("prefix")).thenReturn(Component.text("[Kreiscraft]"));
        config = new StatusConfig();
        server.getPluginManager().registerEvents(new StatusListener(service, server, () -> config, messages), plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static String teamName(Player player) {
        return "kc_" + player.getUniqueId().toString().substring(0, 8);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void onJoin_appliesScoreboardTeam() {
        PlayerMock player = server.addPlayer("TestPlayer");
        Team team = player.getScoreboard().getTeam(teamName(player));
        assertThat(team).isNotNull();
        assertThat(team.hasEntry(player.getName())).isTrue();
    }

    @Test
    void onJoin_formatsNameInJoinMessage() {
        PlayerMock player = server.addPlayer("Bob");
        Status status = new Status("<gold>Admin", "<blue>[A]", GOLD);
        when(service.get(player.getUniqueId())).thenReturn(status);
        PlayerJoinEvent event = new PlayerJoinEvent(player,
                Component.translatable("multiplayer.player.joined", Component.text("Bob"))
                        .color(NamedTextColor.YELLOW));

        server.getPluginManager().callEvent(event);

        assertThat(plain(event.joinMessage())).isEqualTo("[Kreiscraft] » Admin Bob [A]");
        assertThat(event.joinMessage()).isEqualTo(MiniMessage.miniMessage()
                .deserialize("<kc-prefix><gray> » <gold>Admin Bob <blue>[A]",
                        Placeholder.component(
                                "kc-prefix", Component.text("[Kreiscraft]"))));

        PlayerJoinEvent custom = new PlayerJoinEvent(player, Component.text("Welcome Bob!"));
        server.getPluginManager().callEvent(custom);
        assertThat(plain(custom.joinMessage())).isEqualTo("[Kreiscraft] » Admin Bob [A]");

        PlayerJoinEvent suppressed = new PlayerJoinEvent(player, (Component) null);
        server.getPluginManager().callEvent(suppressed);
        assertThat(suppressed.joinMessage()).isNull();
    }

    @Test
    void onQuit_usesReverseArrowAndCurrentConfiguration() {
        PlayerMock player = server.addPlayer("Bob");
        when(service.get(player.getUniqueId())).thenReturn(new Status("<gold>Admin", "[A]", GOLD));
        PlayerQuitEvent event = new PlayerQuitEvent(player, Component.text("Bob left"),
                PlayerQuitEvent.QuitReason.DISCONNECTED);

        server.getPluginManager().callEvent(event);
        assertThat(plain(event.quitMessage())).isEqualTo("[Kreiscraft] « Admin Bob [A]");

        config = new StatusConfig("Hello <name-colored>", "Bye <player-prefix><name-colored><player-suffix>");
        server.getPluginManager().callEvent(event);
        assertThat(plain(event.quitMessage())).isEqualTo("Bye Admin Bob [A]");

        PlayerJoinEvent join = new PlayerJoinEvent(player, Component.text("Bob joined"));
        server.getPluginManager().callEvent(join);
        assertThat(plain(join.joinMessage())).isEqualTo("Hello Bob");

        PlayerQuitEvent suppressed = new PlayerQuitEvent(player, (Component) null,
                PlayerQuitEvent.QuitReason.DISCONNECTED);
        server.getPluginManager().callEvent(suppressed);
        assertThat(suppressed.quitMessage()).isNull();
    }

    @Test
    void onJoin_appliesPrefixSuffixAndColor() {
        PlayerMock player = server.addPlayer("TestPlayer");
        Team team = player.getScoreboard().getTeam(teamName(player));
        assertThat(plain(team.prefix())).isEqualTo("Player ");
        assertThat(plain(team.suffix())).isEmpty();
        assertThat(team.color()).isEqualTo(NamedTextColor.GRAY);
    }

    @Test
    void onJoin_setsDisplayNameWithPrefixNameColourAndSuffix() {
        PlayerMock player = new PlayerMock(server, "Bob");
        Status status = new Status("<gold>Admin </gold>", "<gray> [A]</gray>", GOLD);
        when(service.get(player.getUniqueId())).thenReturn(status);

        server.addPlayer(player);

        assertThat(plain(player.displayName())).isEqualTo("Admin Bob [A]");
    }

    @Test
    void onJoin_emptyAffixesAddNoWhitespace() {
        PlayerMock player = new PlayerMock(server, "Bob");
        when(service.get(player.getUniqueId())).thenReturn(new Status("", "", GOLD));

        server.addPlayer(player);

        assertThat(plain(player.displayName())).isEqualTo("Bob");
        Team team = player.getScoreboard().getTeam(teamName(player));
        assertThat(plain(team.prefix())).isEmpty();
        assertThat(plain(team.suffix())).isEmpty();
    }

    @Test
    void onJoin_setsPlayerListNameWithFullStatus() {
        PlayerMock player = new PlayerMock(server, "Bob");
        Status status = new Status("<gold>Admin </gold>", " [A]", GOLD);
        when(service.get(player.getUniqueId())).thenReturn(status);

        server.addPlayer(player);

        assertThat(plain(player.playerListName())).isEqualTo("Admin Bob [A]");
        assertThat(player.playerListName()).isEqualTo(player.displayName());
    }

    @Test
    void onJoin_reappliesIdentityToEveryOnlinePlayer() {
        Status aliceStatus = new Status("<aqua>Alice </aqua>", " [A]", 0x5555FF);
        PlayerMock alice = new PlayerMock(server, "Alice");
        when(service.get(alice.getUniqueId())).thenReturn(aliceStatus);
        server.addPlayer(alice);

        // A later join must leave the already-online player's identity intact.
        server.addPlayer("Bob");

        assertThat(plain(alice.displayName())).isEqualTo("Alice Alice [A]");
        assertThat(alice.playerListName()).isEqualTo(aliceStatus.displayName("Alice"));
    }

    @Test
    void onJoin_callsServiceGet() {
        PlayerMock player = server.addPlayer("AnotherPlayer");
        verify(service, atLeastOnce()).get(player.getUniqueId());
    }

    @Test
    void onJoin_propagatesJoiningPlayerToExistingViewers() {
        PlayerMock alice = server.addPlayer("Alice");
        Scoreboard aliceScoreboard = server.getScoreboardManager().getNewScoreboard();
        alice.setScoreboard(aliceScoreboard);

        Status bobStatus = new Status("<gold>Bob </gold>", " [B]", GOLD);
        PlayerMock bob = new PlayerMock(server, "Bob");
        when(service.get(bob.getUniqueId())).thenReturn(bobStatus);
        server.addPlayer(bob);

        Team team = aliceScoreboard.getTeam(teamName(bob));
        assertThat(team).isNotNull();
        assertThat(team.hasEntry(bob.getName())).isTrue();
        assertThat(plain(team.prefix())).isEqualTo("Bob ");
        assertThat(plain(team.suffix())).isEqualTo(" [B]");
        assertThat(team.color()).isEqualTo(NamedTextColor.GOLD);
    }

    @Test
    void onJoin_appliesExistingPlayersToJoiningPlayersScoreboard() {
        Status aliceStatus = new Status("<aqua>Alice </aqua>", " [A]", 0x5555FF);
        PlayerMock alice = new PlayerMock(server, "Alice");
        when(service.get(alice.getUniqueId())).thenReturn(aliceStatus);
        server.addPlayer(alice);

        PlayerMock bob = server.addPlayer("Bob");
        Scoreboard bobScoreboard = server.getScoreboardManager().getNewScoreboard();
        bob.setScoreboard(bobScoreboard);

        // Simulate the join refresh for a player whose scoreboard was just created.
        server.getPluginManager().callEvent(new PlayerJoinEvent(bob, Component.text("joined")));

        Team team = bobScoreboard.getTeam(teamName(alice));
        assertThat(team).isNotNull();
        assertThat(team.hasEntry(alice.getName())).isTrue();
        assertThat(plain(team.prefix())).isEqualTo("Alice ");
        assertThat(plain(team.suffix())).isEqualTo(" [A]");
        assertThat(team.color()).isEqualTo(NamedTextColor.BLUE);
    }

    @Test
    void onStatusChanged_reappliesTeamWithUpdatedPrefixSuffixAndColor() {
        PlayerMock player = server.addPlayer("OnlinePlayer");
        String teamName = teamName(player);

        Status updated = new Status("<red>Admin </red>", " <gold>star", GOLD);
        when(service.get(player.getUniqueId())).thenReturn(updated);

        StatusChangedEvent event =
                new StatusChangedEvent(player.getUniqueId(), Status.defaults(), updated);
        server.getPluginManager().callEvent(event);

        Team team = player.getScoreboard().getTeam(teamName);
        assertThat(team).isNotNull();
        assertThat(plain(team.prefix())).isEqualTo("Admin ");
        assertThat(plain(team.suffix())).isEqualTo(" star");
        assertThat(team.color()).isEqualTo(NamedTextColor.GOLD);
    }

    @Test
    void onStatusChanged_updatesDisplayNameAndPlayerListName() {
        PlayerMock player = server.addPlayer("OnlinePlayer");

        Status updated = new Status("<red>Admin </red>", " [A]", GOLD);
        when(service.get(player.getUniqueId())).thenReturn(updated);

        server.getPluginManager()
                .callEvent(new StatusChangedEvent(player.getUniqueId(), Status.defaults(), updated));

        assertThat(plain(player.displayName())).isEqualTo("Admin OnlinePlayer [A]");
        assertThat(player.playerListName()).isEqualTo(updated.displayName("OnlinePlayer"));
    }

    @Test
    void onStatusChanged_propagatesToEveryOnlineViewersScoreboard() {
        PlayerMock alice = server.addPlayer("Alice");
        Scoreboard aliceScoreboard = server.getScoreboardManager().getNewScoreboard();
        alice.setScoreboard(aliceScoreboard);

        PlayerMock bob = server.addPlayer("Bob");
        Scoreboard bobScoreboard = server.getScoreboardManager().getNewScoreboard();
        bob.setScoreboard(bobScoreboard);

        Status updated = new Status("<gold>Admin </gold>", " [A]", GOLD);
        when(service.get(bob.getUniqueId())).thenReturn(updated);

        server.getPluginManager()
                .callEvent(new StatusChangedEvent(bob.getUniqueId(), Status.defaults(), updated));

        for (Scoreboard scoreboard : new Scoreboard[] {aliceScoreboard, bobScoreboard}) {
            Team team = scoreboard.getTeam(teamName(bob));
            assertThat(team).isNotNull();
            assertThat(team.hasEntry(bob.getName())).isTrue();
            assertThat(plain(team.prefix())).isEqualTo("Admin ");
            assertThat(plain(team.suffix())).isEqualTo(" [A]");
            assertThat(team.color()).isEqualTo(NamedTextColor.GOLD);
        }
    }

    @Test
    void onStatusChanged_ignoresOfflinePlayer() {
        UUID offlineId = UUID.randomUUID();
        StatusChangedEvent event = new StatusChangedEvent(
                offlineId, Status.defaults(), new Status("<red>X</red>", "", GOLD));
        // Should not throw — offline players are silently skipped
        server.getPluginManager().callEvent(event);
    }

    @Test
    void onJoin_sharedScoreboard_deduplicatesTeamAndIdentityUpdates() {
        Server mockServer = mock(Server.class);
        List<Player> online = new ArrayList<>();
        doAnswer(inv -> List.copyOf(online)).when(mockServer).getOnlinePlayers();
        StatusListener listener = new StatusListener(service, mockServer, () -> config, messages);

        Scoreboard sharedBoard = statefulScoreboard();
        Player alice = statefulPlayer("Alice", sharedBoard);
        Player bob = statefulPlayer("Bob", sharedBoard);
        Player charlie = statefulPlayer("Charlie", sharedBoard);

        online.add(alice);
        listener.onJoin(new PlayerJoinEvent(alice, (Component) null));

        Team aliceTeam = sharedBoard.getTeam(teamName(alice));
        assertThat(aliceTeam).isNotNull();
        verify(aliceTeam, times(1)).prefix(any(Component.class));
        verify(aliceTeam, never()).suffix(any(Component.class));
        verify(aliceTeam, times(1)).color(any(NamedTextColor.class));
        verify(aliceTeam, times(1)).addEntry("Alice");
        verify(alice, times(1)).displayName(any(Component.class));
        verify(alice, times(1)).playerListName(any(Component.class));

        online.add(bob);
        listener.onJoin(new PlayerJoinEvent(bob, (Component) null));

        online.add(charlie);
        listener.onJoin(new PlayerJoinEvent(charlie, (Component) null));
        // Repeated join with unchanged status must not trigger redundant setters.
        listener.onJoin(new PlayerJoinEvent(charlie, (Component) null));

        Team bobTeam = sharedBoard.getTeam(teamName(bob));
        Team charlieTeam = sharedBoard.getTeam(teamName(charlie));
        assertThat(bobTeam).isNotNull();
        assertThat(charlieTeam).isNotNull();

        for (Team team : new Team[] {aliceTeam, bobTeam, charlieTeam}) {
            verify(team, times(1)).prefix(any(Component.class));
            verify(team, never()).suffix(any(Component.class));
            verify(team, times(1)).color(any(NamedTextColor.class));
            verify(team, times(1)).addEntry(anyString());
        }
        for (Player player : new Player[] {alice, bob, charlie}) {
            verify(player, times(1)).displayName(any(Component.class));
            verify(player, times(1)).playerListName(any(Component.class));
        }
    }

    @Test
    void onStatusChanged_sharedScoreboard_updatesOnceAndSkipsUnchanged() {
        Server mockServer = mock(Server.class);
        List<Player> online = new ArrayList<>();
        doAnswer(inv -> List.copyOf(online)).when(mockServer).getOnlinePlayers();
        StatusListener listener = new StatusListener(service, mockServer, () -> config, messages);

        Scoreboard sharedBoard = statefulScoreboard();
        Player alice = statefulPlayer("Alice", sharedBoard);
        Player bob = statefulPlayer("Bob", sharedBoard);
        Player charlie = statefulPlayer("Charlie", sharedBoard);
        when(mockServer.getPlayer(alice.getUniqueId())).thenReturn(alice);
        online.addAll(List.of(alice, bob, charlie));

        listener.onJoin(new PlayerJoinEvent(alice, (Component) null));
        Team aliceTeam = sharedBoard.getTeam(teamName(alice));
        assertThat(aliceTeam).isNotNull();

        // Prefix-only change: prefix updated once (not 3x for 3 viewers); color/entry untouched.
        Status prefixChanged = new Status("<red>Admin </red>", "", Status.defaults().color());
        when(service.get(alice.getUniqueId())).thenReturn(prefixChanged);
        listener.onStatusChanged(new StatusChangedEvent(alice.getUniqueId(), Status.defaults(), prefixChanged));

        assertThat(plain(aliceTeam.prefix())).isEqualTo("Admin ");
        assertThat(plain(alice.displayName())).isEqualTo("Admin Alice");
        verify(aliceTeam, times(2)).prefix(any(Component.class));
        verify(aliceTeam, never()).suffix(any(Component.class));
        verify(aliceTeam, times(1)).color(any(NamedTextColor.class));
        verify(aliceTeam, times(1)).addEntry("Alice");
        verify(alice, times(2)).displayName(any(Component.class));
        verify(alice, times(2)).playerListName(any(Component.class));

        // Repeating the same unchanged status triggers zero additional mutations.
        listener.onStatusChanged(new StatusChangedEvent(alice.getUniqueId(), prefixChanged, prefixChanged));
        verify(aliceTeam, times(2)).prefix(any(Component.class));
        verify(aliceTeam, times(1)).color(any(NamedTextColor.class));
        verify(alice, times(2)).displayName(any(Component.class));
        verify(alice, times(2)).playerListName(any(Component.class));

        // Suffix and color change: updated once each on the shared scoreboard.
        Status suffixAndColorChanged = new Status("<red>Admin </red>", " [A]", GOLD);
        when(service.get(alice.getUniqueId())).thenReturn(suffixAndColorChanged);
        listener.onStatusChanged(
                new StatusChangedEvent(alice.getUniqueId(), prefixChanged, suffixAndColorChanged));

        assertThat(plain(aliceTeam.suffix())).isEqualTo(" [A]");
        assertThat(aliceTeam.color()).isEqualTo(NamedTextColor.GOLD);
        verify(aliceTeam, times(2)).prefix(any(Component.class));
        verify(aliceTeam, times(1)).suffix(any(Component.class));
        verify(aliceTeam, times(2)).color(any(NamedTextColor.class));
    }

    @Test
    void onJoinAndStatusChanged_distinctScoreboards_updatesEachUniqueScoreboardOnce() {
        Server mockServer = mock(Server.class);
        List<Player> online = new ArrayList<>();
        doAnswer(inv -> List.copyOf(online)).when(mockServer).getOnlinePlayers();
        StatusListener listener = new StatusListener(service, mockServer, () -> config, messages);

        Scoreboard boardA = statefulScoreboard();
        Scoreboard boardB = statefulScoreboard();
        Player alice = statefulPlayer("Alice", boardA);
        Player bob = statefulPlayer("Bob", boardB);
        Player charlie = statefulPlayer("Charlie", boardB);
        when(mockServer.getPlayer(alice.getUniqueId())).thenReturn(alice);

        online.add(alice);
        listener.onJoin(new PlayerJoinEvent(alice, (Component) null));

        online.add(bob);
        listener.onJoin(new PlayerJoinEvent(bob, (Component) null));

        online.add(charlie);
        listener.onJoin(new PlayerJoinEvent(charlie, (Component) null));

        Status updated = new Status("<gold>Owner </gold>", " [O]", GOLD);
        when(service.get(alice.getUniqueId())).thenReturn(updated);
        listener.onStatusChanged(new StatusChangedEvent(alice.getUniqueId(), Status.defaults(), updated));

        for (Scoreboard board : new Scoreboard[] {boardA, boardB}) {
            Team aliceTeam = board.getTeam(teamName(alice));
            assertThat(aliceTeam).isNotNull();
            assertThat(plain(aliceTeam.prefix())).isEqualTo("Owner ");
            assertThat(plain(aliceTeam.suffix())).isEqualTo(" [O]");
            assertThat(aliceTeam.color()).isEqualTo(NamedTextColor.GOLD);
            assertThat(aliceTeam.hasEntry("Alice")).isTrue();
            verify(aliceTeam, times(2)).prefix(any(Component.class));
            verify(aliceTeam, times(1)).suffix(any(Component.class));
            verify(aliceTeam, times(2)).color(any(NamedTextColor.class));
            verify(aliceTeam, times(1)).addEntry("Alice");
        }
    }

    private static Scoreboard statefulScoreboard() {
        Scoreboard board = mock(Scoreboard.class);
        Map<String, Team> teams = new HashMap<>();
        lenient().when(board.getTeam(anyString())).thenAnswer(inv -> teams.get(inv.getArgument(0, String.class)));
        lenient().when(board.registerNewTeam(anyString())).thenAnswer(inv -> {
            String name = inv.getArgument(0, String.class);
            Team team = statefulTeam();
            teams.put(name, team);
            return team;
        });
        return board;
    }

    private static Team statefulTeam() {
        Team team = mock(Team.class);
        Component[] prefix = {Component.empty()};
        Component[] suffix = {Component.empty()};
        NamedTextColor[] color = {null};
        Set<String> entries = new HashSet<>();

        lenient().when(team.prefix()).thenAnswer(inv -> prefix[0]);
        lenient().doAnswer(inv -> {
            prefix[0] = inv.getArgument(0, Component.class);
            return null;
        }).when(team).prefix(any(Component.class));

        lenient().when(team.suffix()).thenAnswer(inv -> suffix[0]);
        lenient().doAnswer(inv -> {
            suffix[0] = inv.getArgument(0, Component.class);
            return null;
        }).when(team).suffix(any(Component.class));

        lenient().when(team.hasColor()).thenAnswer(inv -> color[0] != null);
        lenient().when(team.color()).thenAnswer(inv -> {
            if (color[0] == null) {
                throw new IllegalStateException("Team does not have a color");
            }
            return color[0];
        });
        lenient().doAnswer(inv -> {
            color[0] = inv.getArgument(0, NamedTextColor.class);
            return null;
        }).when(team).color(any(NamedTextColor.class));

        lenient().when(team.hasEntry(anyString()))
                .thenAnswer(inv -> entries.contains(inv.getArgument(0, String.class)));
        lenient().doAnswer(inv -> {
            entries.add(inv.getArgument(0, String.class));
            return null;
        }).when(team).addEntry(anyString());

        return team;
    }

    private static Player statefulPlayer(String name, Scoreboard scoreboard) {
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        Component[] displayName = {Component.text(name)};
        Component[] playerListName = {Component.text(name)};

        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.getName()).thenReturn(name);
        lenient().when(player.getScoreboard()).thenReturn(scoreboard);

        lenient().when(player.displayName()).thenAnswer(inv -> displayName[0]);
        lenient().doAnswer(inv -> {
            displayName[0] = inv.getArgument(0, Component.class);
            return null;
        }).when(player).displayName(any(Component.class));

        lenient().when(player.playerListName()).thenAnswer(inv -> playerListName[0]);
        lenient().doAnswer(inv -> {
            playerListName[0] = inv.getArgument(0, Component.class);
            return null;
        }).when(player).playerListName(any(Component.class));

        return player;
    }
}
