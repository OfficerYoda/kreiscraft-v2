package de.kreiscraft.modules.spawn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.kreiscraft.core.config.YamlConfigService;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent;
import java.io.IOException;
import java.nio.file.Path;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

class SpawnPointListenerTest {

    private ServerMock server;
    private World world;
    private DefaultSpawnService service;

    @BeforeEach
    void setUp(@TempDir Path tmp) throws IOException {
        server = MockBukkit.mock();
        PluginMock plugin = MockBukkit.createMockPlugin();
        world = server.addSimpleWorld("world");

        YamlConfigService configService = new YamlConfigService(tmp, getClass().getClassLoader());
        service = new DefaultSpawnService(configService, () -> new SpawnConfig(50, null, null));
        server.getPluginManager().registerEvents(new SpawnPointListener(service), plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private AsyncPlayerSpawnLocationEvent join(boolean newPlayer) throws InterruptedException {
        var event = new AsyncPlayerSpawnLocationEvent(
                mock(PlayerConfigurationConnection.class), new Location(world, 123, 80, 456), newPlayer);
        // Async events refuse to fire on the main thread, as in production.
        Thread thread = new Thread(() -> server.getPluginManager().callEvent(event));
        thread.start();
        thread.join();
        return event;
    }

    private PlayerRespawnEvent respawn(boolean bed, boolean anchor) {
        PlayerMock player = server.addPlayer();
        var event = new PlayerRespawnEvent(player, new Location(world, 123, 80, 456), bed, anchor);
        server.getPluginManager().callEvent(event);
        return event;
    }

    @Test
    void newPlayer_spawnsAtExactConfiguredLocation() throws InterruptedException {
        Location spawn = new Location(world, 10.5, 70, -3.5, 90f, 15f);
        service.setSpawn(spawn);

        assertThat(join(true).getSpawnLocation()).isEqualTo(spawn);
    }

    @Test
    void returningPlayer_isLeftAlone() throws InterruptedException {
        service.setSpawn(new Location(world, 10.5, 70, -3.5));

        assertThat(join(false).getSpawnLocation()).isEqualTo(new Location(world, 123, 80, 456));
    }

    @Test
    void newPlayer_withoutConfiguredSpawn_keepsVanillaLocation() throws InterruptedException {
        assertThat(join(true).getSpawnLocation()).isEqualTo(new Location(world, 123, 80, 456));
    }

    @Test
    void respawnWithoutBed_goesToExactConfiguredLocation() {
        Location spawn = new Location(world, 10.5, 70, -3.5, 90f, 15f);
        service.setSpawn(spawn);

        assertThat(respawn(false, false).getRespawnLocation()).isEqualTo(spawn);
    }

    @Test
    void respawnAtBedOrAnchor_isLeftAlone() {
        service.setSpawn(new Location(world, 10.5, 70, -3.5));

        assertThat(respawn(true, false).getRespawnLocation())
                .isEqualTo(new Location(world, 123, 80, 456));
        assertThat(respawn(false, true).getRespawnLocation())
                .isEqualTo(new Location(world, 123, 80, 456));
    }

    @Test
    void respawnWithoutConfiguredSpawn_keepsVanillaLocation() {
        assertThat(respawn(false, false).getRespawnLocation())
                .isEqualTo(new Location(world, 123, 80, 456));
    }
}
