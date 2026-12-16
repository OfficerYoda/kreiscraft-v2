package de.kreiscraft.modules.spawn;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.core.config.YamlConfigService;
import java.io.IOException;
import java.nio.file.Path;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

class SpawnProtectionListenerTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp(@TempDir Path tmp) throws IOException {
        server = MockBukkit.mock();
        PluginMock plugin = MockBukkit.createMockPlugin();
        world = server.addSimpleWorld("world");

        YamlConfigService configService = new YamlConfigService(tmp, getClass().getClassLoader());
        DefaultSpawnService service = new DefaultSpawnService(configService,
                () -> new SpawnConfig(30, null, null));
        service.setSpawn(new Location(world, 0, 64, 0));

        server.getPluginManager().registerEvents(new SpawnProtectionListener(service), plugin);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private EntityDamageEvent damage(PlayerMock player, DamageCause cause) {
        EntityDamageEvent event = new EntityDamageEvent(player, cause, 4.0);
        server.getPluginManager().callEvent(event);
        return event;
    }

    @Test
    void anyDamageInsideZone_isCancelled() {
        PlayerMock player = server.addPlayer("inside");
        player.setLocation(new Location(world, 5, 64, 5));

        for (DamageCause cause : new DamageCause[] {
                DamageCause.FALL, DamageCause.FIRE, DamageCause.ENTITY_ATTACK,
                DamageCause.STARVATION, DamageCause.VOID, DamageCause.CUSTOM}) {
            assertThat(damage(player, cause).isCancelled()).as(cause.name()).isTrue();
        }
    }

    @Test
    void killCommandInsideZone_isNotCancelled() {
        PlayerMock player = server.addPlayer("killed");
        player.setLocation(new Location(world, 5, 64, 5));

        assertThat(damage(player, DamageCause.KILL).isCancelled()).isFalse();
    }

    @Test
    void damageOutsideZone_isNotCancelled() {
        PlayerMock player = server.addPlayer("outside");
        player.setLocation(new Location(world, 100, 64, 100));

        assertThat(damage(player, DamageCause.FALL).isCancelled()).isFalse();
    }

    @Test
    void damageInsideRadiusButFarBelow_isNotCancelled() {
        PlayerMock player = server.addPlayer("underground");
        player.setLocation(new Location(world, 0, 20, 0));

        assertThat(damage(player, DamageCause.FALL).isCancelled()).isFalse();
    }
}
