package de.kreiscraft.modules.spawn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.kreiscraft.core.config.ConfigEdit;
import de.kreiscraft.core.config.ConfigEditResult;
import de.kreiscraft.core.config.ConfigService;
import de.kreiscraft.core.config.ServerConfigSchema;
import de.kreiscraft.core.config.YamlConfigService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

class DefaultSpawnServiceTest {

    @TempDir
    Path tmp;

    private ServerMock server;
    private World world;
    private YamlConfigService config;
    private SpawnConfig moduleConfig;
    private DefaultSpawnService service;

    @BeforeEach
    void setUp() throws IOException {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        config = new YamlConfigService(tmp, getClass().getClassLoader());
        moduleConfig = new SpawnConfig(50, null, null);
        service = new DefaultSpawnService(config, () -> moduleConfig);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    // ── fresh defaults ──────────────────────────────────────────────────────

    @Test
    void spawnLocation_returnsEmptyBeforeSet() {
        assertThat(service.spawnLocation()).isEmpty();
    }

    @Test
    void freshService_readsNoRetiredDataFile() {
        // There is no migration from data/spawn.yml. A fresh service starts with nothing set even
        // when an old data file happens to exist.
        assertThat(service.spawnLocation()).isEmpty();
        assertThat(Files.exists(tmp.resolve("data/spawn.yml"))).isFalse();
    }

    // ── write through Server Configuration ──────────────────────────────────

    @Test
    void setSpawn_thenGet_returnsLocation() {
        Location loc = new Location(world, 10, 64, -5);
        service.setSpawn(loc);
        assertThat(service.spawnLocation()).contains(loc);
    }

    @Test
    void setSpawn_persistsToConfigAndNotToDataFile() throws IOException {
        Location loc = new Location(world, 5, 100, 5);
        service.setSpawn(loc);

        ConfigurationNode onDisk = load(tmp.resolve("config.yml"));
        assertThat(onDisk.node("modules", "spawn", "location", "world").getString())
                .isEqualTo("world");
        assertThat(onDisk.node("modules", "spawn", "location", "x").getDouble()).isEqualTo(5.0);
        assertThat(Files.exists(tmp.resolve("data/spawn.yml"))).isFalse();
    }

    @Test
    void setSpawn_roundTripsThroughAFreshService() throws IOException {
        Location loc = new Location(world, 12, 70, 3);
        service.setSpawn(loc);

        YamlConfigService reopened =
                new YamlConfigService(tmp, getClass().getClassLoader());
        DefaultSpawnService restarted =
                new DefaultSpawnService(reopened, () -> new SpawnConfig(50, null, null));

        assertThat(restarted.spawnLocation()).contains(loc);
        Player player = playerAt(world, 12 + 30, 70, 3);
        assertThat(restarted.isInSpawnAccessZone(player)).isTrue(); // 30 <= 50
    }

    // ── Spawn Access Zone (horizontal) ──────────────────────────────────────

    @Test
    void isInSpawnAccessZone_returnsFalse_whenNoSpawnSet() {
        Player player = playerAt(world, 0, 64, 0);
        assertThat(service.isInSpawnAccessZone(player)).isFalse();
    }

    @Test
    void isInSpawnAccessZone_returnsTrue_whenClose() {
        service.setSpawn(new Location(world, 0, 64, 0));
        Player player = playerAt(world, 10, 64, 0);
        assertThat(service.isInSpawnAccessZone(player)).isTrue(); // 10 < 50
    }

    @Test
    void isInSpawnAccessZone_returnsFalse_whenFar() {
        service.setSpawn(new Location(world, 0, 64, 0));
        Player player = playerAt(world, 500, 64, 0);
        assertThat(service.isInSpawnAccessZone(player)).isFalse();
    }

    @Test
    void isInSpawnAccessZone_returnsFalse_whenDifferentWorld() {
        World otherWorld = server.addSimpleWorld("nether");
        service.setSpawn(new Location(world, 0, 64, 0));
        Player player = playerAt(otherWorld, 0, 64, 0);
        assertThat(service.isInSpawnAccessZone(player)).isFalse();
    }

    @Test
    void isInSpawnAccessZone_ignoresVerticalDistance() {
        // User story #50: /spawn eligibility is based only on horizontal distance, so a player
        // directly above/below spawn within the horizontal radius is still eligible.
        service.setSpawn(new Location(world, 0, 64, 0));
        Player player = playerAt(world, 30, 320, 0);
        assertThat(service.isInSpawnAccessZone(player)).isTrue();
    }

    @Test
    void isInSpawnAccessZone_includesExactBoundary() {
        service.setSpawn(new Location(world, 0, 64, 0));

        assertThat(service.isInSpawnAccessZone(playerAt(world, 50, 64, 0))).isTrue();

        // Diagonal exactly on the radius: 3-4-5 scaled to 30-40-50.
        assertThat(service.isInSpawnAccessZone(playerAt(world, 30, 64, 40))).isTrue();

        assertThat(service.isInSpawnAccessZone(playerAt(world, 50.001, 64, 0))).isFalse();
    }

    @Test
    void isInSpawnAccessZone_usesReloadedSpawnRadius() {
        service.setSpawn(new Location(world, 0, 64, 0));
        Player player = playerAt(world, 30, 64, 0);
        assertThat(service.isInSpawnAccessZone(player)).isTrue(); // within 50

        moduleConfig = new SpawnConfig(20, null, null);
        assertThat(service.isInSpawnAccessZone(player)).isFalse(); // 30 > reloaded 20
    }

    // ── Glide Zone (horizontal cylinder) ────────────────────────────────────

    @Test
    void isInGlideZone_returnsFalse_whenNoSpawnSet() {
        Player player = playerAt(world, 0, 64, 0);
        assertThat(service.isInGlideZone(player)).isFalse();
    }

    @Test
    void isInGlideZone_returnsFalse_whenDifferentWorld() {
        World otherWorld = server.addSimpleWorld("nether");
        service.setSpawn(new Location(world, 0, 64, 0));
        Player player = playerAt(otherWorld, 0, 64, 0);
        assertThat(service.isInGlideZone(player)).isFalse();
    }

    @Test
    void isInGlideZone_ignoresVerticalDistance() {
        service.setSpawn(new Location(world, 0, 64, 0));

        assertThat(service.isInGlideZone(playerAt(world, 30, 320, 0))).isTrue();
        assertThat(service.isInGlideZone(playerAt(world, 30, -60, 0))).isTrue();

        // Horizontal 51 is outside regardless of height.
        assertThat(service.isInGlideZone(playerAt(world, 51, 64, 0))).isFalse();
    }

    @Test
    void isInGlideZone_boundaryIsInclusive() {
        service.setSpawn(new Location(world, 0, 64, 0));

        assertThat(service.isInGlideZone(playerAt(world, 50, 64, 0))).isTrue();

        // Diagonal exactly on the radius: 3-4-5 scaled to 30-40-50.
        assertThat(service.isInGlideZone(playerAt(world, 30, 64, 40))).isTrue();

        assertThat(service.isInGlideZone(playerAt(world, 50.001, 64, 0))).isFalse();
    }

    @Test
    void isInGlideZone_usesReloadedSpawnRadius() {
        service.setSpawn(new Location(world, 0, 64, 0));
        Player player = playerAt(world, 40, 64, 0);
        assertThat(service.isInGlideZone(player)).isTrue();

        moduleConfig = new SpawnConfig(30, null, null);
        assertThat(service.isInGlideZone(player)).isFalse();
    }

    @Test
    void syncWorldSpawn_isNoop_whenNoSpawnSet() {
        world.setSpawnLocation(7, 70, 7);
        service.syncWorldSpawn();
        assertThat(world.getSpawnLocation().getBlockX()).isEqualTo(7);
    }

    @Test
    void setSpawn_movesWorldSpawn_andZeroesSpawnRadius() {
        world.setGameRule(org.bukkit.GameRules.RESPAWN_RADIUS, 10);

        service.setSpawn(new Location(world, 12, 70, 3));

        assertThat(world.getSpawnLocation().getBlockX()).isEqualTo(12);
        assertThat(world.getSpawnLocation().getBlockY()).isEqualTo(70);
        assertThat(world.getSpawnLocation().getBlockZ()).isEqualTo(3);
        assertThat(world.getGameRuleValue(org.bukkit.GameRules.RESPAWN_RADIUS)).isEqualTo(0);
    }

    @Test
    void syncWorldSpawn_followsConfigThatChangedOutsideSetSpawn() throws IOException {
        service.setSpawn(new Location(world, 12, 70, 3));
        world.setSpawnLocation(0, 64, 0);
        world.setGameRule(org.bukkit.GameRules.RESPAWN_RADIUS, 10);

        service.syncWorldSpawn();

        assertThat(world.getSpawnLocation().getBlockX()).isEqualTo(12);
        assertThat(world.getGameRuleValue(org.bukkit.GameRules.RESPAWN_RADIUS)).isEqualTo(0);
    }

    @Test
    void optionalSpawnLocation_onInitialLoad() {
        Optional<Location> opt = service.spawnLocation();
        assertThat(opt).isEmpty();
    }

    // ── cache behavior & invalidation ───────────────────────────────────────

    @Test
    void spawnLocation_reusesCachedLocationForSameConfigRoot() {
        service.setSpawn(new Location(world, 10, 64, -5));
        ConfigurationNode spiedRoot = spy(config.root());
        ConfigService configStub = mock(ConfigService.class);
        when(configStub.root()).thenReturn(spiedRoot);
        DefaultSpawnService cachedService = new DefaultSpawnService(configStub, () -> moduleConfig);

        assertThat(cachedService.spawnLocation()).contains(new Location(world, 10, 64, -5));
        assertThat(cachedService.spawnLocation()).contains(new Location(world, 10, 64, -5));
        assertThat(cachedService.isInSpawnAccessZone(playerAt(world, 10, 64, -5))).isTrue();
        assertThat(cachedService.isInGlideZone(playerAt(world, 100, 64, -5))).isFalse();

        verify(spiedRoot, times(1)).node("modules", "spawn", "location");
    }

    @Test
    void spawnLocation_invalidatesCacheOnSetSpawnGuiEditAndReload() throws IOException {
        Location first = new Location(world, 10, 64, 0);
        service.setSpawn(first);
        assertThat(service.spawnLocation()).contains(first);
        assertThat(service.isInSpawnAccessZone(playerAt(world, 10, 64, 0))).isTrue();

        // /setspawn invalidates cached location
        Location second = new Location(world, 200, 64, 0);
        service.setSpawn(second);
        assertThat(service.spawnLocation()).contains(second);
        assertThat(service.isInSpawnAccessZone(playerAt(world, 10, 64, 0))).isFalse();
        assertThat(service.isInSpawnAccessZone(playerAt(world, 200, 64, 0))).isTrue();

        // Direct ConfigService.edit (e.g. config GUI) swaps root and invalidates cache
        Location third = new Location(world, 400, 70, 0);
        ConfigEditResult result =
                config.edit(new ConfigEdit(ServerConfigSchema.spawnLocation(), third));
        assertThat(result).isInstanceOf(ConfigEditResult.Applied.class);
        assertThat(service.spawnLocation()).contains(third);
        assertThat(service.isInSpawnAccessZone(playerAt(world, 400, 70, 0))).isTrue();

        // External file change + config.reload() swaps root and invalidates cache
        Path configFile = tmp.resolve("config.yml");
        String updated = Files.readString(configFile).replace("x: 400.0", "x: 600.0");
        Files.writeString(configFile, updated);
        config.reload();
        assertThat(service.spawnLocation()).contains(new Location(world, 600, 70, 0));
        assertThat(service.isInSpawnAccessZone(playerAt(world, 600, 70, 0))).isTrue();
    }

    @Test
    void spawnLocation_mutatingReturnedLocation_doesNotCorruptCache() {
        Location original = new Location(world, 10, 64, -5, 90f, 15f);
        service.setSpawn(original);

        Location returned = service.spawnLocation().orElseThrow();
        returned.setX(9999);
        returned.setZ(9999);
        returned.setYaw(0f);

        assertThat(service.spawnLocation()).contains(original);
        assertThat(service.isInSpawnAccessZone(playerAt(world, 10, 64, -5))).isTrue();
        assertThat(service.isInSpawnAccessZone(playerAt(world, 9999, 64, 9999))).isFalse();
    }

    private static Player playerAt(World targetWorld, double x, double y, double z) {
        Player player = mock(Player.class);
        when(player.getWorld()).thenReturn(targetWorld);
        when(player.getX()).thenReturn(x);
        when(player.getZ()).thenReturn(z);
        return player;
    }

    private static ConfigurationNode load(Path file) throws IOException {
        return YamlConfigurationLoader.builder().path(file).build().load();
    }
}
