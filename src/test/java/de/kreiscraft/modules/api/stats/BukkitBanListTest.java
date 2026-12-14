package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;
import java.util.UUID;
import org.bukkit.BanList;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class BukkitBanListTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    @SuppressWarnings("deprecation")
    void readsTheUuidsOfBannedProfiles() {
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        server.addPlayer("Carol");
        BanList<com.destroystokyo.paper.profile.PlayerProfile> bans = server.getBanList(BanList.Type.PROFILE);
        bans.addBan(alice.getPlayerProfile(), "griefing", (java.util.Date) null, "admin");
        bans.addBan(bob.getPlayerProfile(), "cheating", (java.util.Date) null, "admin");

        assertThat(BukkitBanList.read(server)).containsExactlyInAnyOrder(alice.getUniqueId(), bob.getUniqueId());
    }

    @Test
    void anEmptyBanListIsEmpty() {
        assertThat(BukkitBanList.read(server)).isEmpty();
    }

    @Test
    void bannedPlayersWhoseBanAlreadyExpiredAreNotCounted() {
        Server stub = mock(Server.class);
        OfflinePlayer active = mock(OfflinePlayer.class);
        OfflinePlayer expired = mock(OfflinePlayer.class);
        UUID activeId = new UUID(0, 1);
        when(active.getUniqueId()).thenReturn(activeId);
        when(active.isBanned()).thenReturn(true);
        when(expired.getUniqueId()).thenReturn(new UUID(0, 2));
        when(expired.isBanned()).thenReturn(false);
        when(stub.getBannedPlayers()).thenReturn(Set.of(active, expired));

        assertThat(BukkitBanList.read(stub)).containsExactly(activeId);
    }

    @Test
    void aServerWithoutBanSupportCountsNobodyAsBanned() {
        assertThat(BukkitBanList.read(mock(Server.class))).isEmpty();
    }
}
