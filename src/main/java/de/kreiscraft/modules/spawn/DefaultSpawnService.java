package de.kreiscraft.modules.spawn;

import de.kreiscraft.core.config.ConfigService;
import de.kreiscraft.core.config.ServerConfigSchema;
import java.util.Optional;
import java.util.function.Supplier;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.serialize.SerializationException;

/**
 * Default implementation of {@link SpawnService}.
 *
 * <p>The spawn location is operator-owned Server Configuration, so it is read from and written to
 * {@code config.yml} through {@link ConfigService}. The parsed {@link Location} is cached per
 * {@link ConfigService#root()} snapshot so command edits, GUI edits, and {@code /kreiscraft reload}
 * (each of which swaps the root node) are observed immediately without re-deserializing on hot
 * paths.
 *
 * <p>The single Spawn Radius lives in the spawn module configuration, read live through the
 * supplied {@link Supplier} so both the Spawn Access Zone and the Glide Zone (both horizontal XZ) track
 * reloads.
 */
public final class DefaultSpawnService implements SpawnService {

    private static final String MODULE = "spawn";
    private static final String LOCATION = "location";

    private record CachedSpawn(ConfigurationNode root, Location location) {
    }

    private final ConfigService config;
    private final Supplier<SpawnConfig> moduleConfig;
    private volatile CachedSpawn cached;

    public DefaultSpawnService(ConfigService config, Supplier<SpawnConfig> moduleConfig) {
        this.config = config;
        this.moduleConfig = moduleConfig;
    }

    @Override
    public Optional<Location> spawnLocation() {
        Location spawn = cachedSpawnLocation();
        return spawn == null ? Optional.empty() : Optional.of(spawn.clone());
    }

    @Override
    public void setSpawn(Location location) {
        config.applyEdit(ServerConfigSchema.spawnLocation(), location);
        cached = null;
        syncWorldSpawn();
    }

    @Override
    public void syncWorldSpawn() {
        Location spawn = spawnLocation().orElse(null);
        if (spawn == null || spawn.getWorld() == null) {
            return;
        }
        World world = spawn.getWorld();
        world.setSpawnLocation(spawn);
        world.setGameRule(GameRules.RESPAWN_RADIUS, 0);
    }

    @Override
    public boolean isInSpawnAccessZone(Player player) {
        Location spawnLoc = cachedSpawnLocation();
        if (spawnLoc == null) {
            return false;
        }
        World spawnWorld = spawnLoc.getWorld();
        if (spawnWorld == null || !spawnWorld.equals(player.getWorld())) {
            return false;
        }
        double dx = spawnLoc.getX() - player.getX();
        double dz = spawnLoc.getZ() - player.getZ();
        return Math.hypot(dx, dz) <= spawnRadius();
    }

    @Override
    public boolean isInGlideZone(Player player) {
        return isInSpawnAccessZone(player);
    }

    private Location cachedSpawnLocation() {
        ConfigurationNode root = config.root();
        if (root == null) {
            // Test stubs that only mock config.module("spawn") leave root() null.
            return readSpawnLocation(config.module(MODULE).node(LOCATION));
        }
        CachedSpawn snapshot = cached;
        if (snapshot != null && snapshot.root() == root) {
            return snapshot.location();
        }
        Location loaded = readSpawnLocation(root.node("modules", MODULE, LOCATION));
        if (loaded == null || loaded.getWorld() != null) {
            cached = new CachedSpawn(root, loaded);
        }
        return loaded;
    }

    private static Location readSpawnLocation(ConfigurationNode node) {
        if (node.virtual() || node.isNull()) {
            return null;
        }
        try {
            return node.get(Location.class);
        } catch (SerializationException e) {
            throw new IllegalStateException("invalid spawn location in Server Configuration", e);
        }
    }

    /** The configured Spawn Radius. */
    private int spawnRadius() {
        return moduleConfig.get().spawnRadius();
    }
}
