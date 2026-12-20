package de.kreiscraft.modules.shatteredcrown;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.World;

/** Frozen ground heights shared by a warning, flight path and damage footprint. */
final class AttackSurface {
    private final World world;
    private final double referenceY;
    private final Map<Long, Integer> heights = new HashMap<>();

    private AttackSurface(Location center) {
        this.world = center.getWorld();
        this.referenceY = center.getY();
    }

    static AttackSurface capture(Location center, double halfX, double halfZ,
            Predicate<Location> footprint, EncounterArena arena) {
        var surface = new AttackSurface(center);
        for (int x = (int) Math.floor(center.getX() - halfX - 1); x <= Math.floor(center.getX() + halfX + 1); x++) {
            for (int z = (int) Math.floor(center.getZ() - halfZ - 1); z <= Math.floor(center.getZ() + halfZ + 1); z++) {
                Location spot = new Location(center.getWorld(), x + 0.5, center.getY(), z + 0.5);
                if (!footprint.test(spot)) {
                    continue;
                }
                Location ground = column(spot, 6, 6);
                if (!arena.contains(spot)) {
                    arena.reject("shattered-crown.reject-surface-outside");
                    return null;
                }
                // ponytail: holes have no surface to project; surviving footing still defines valid attack geometry.
                if (ground == null) {
                    continue;
                }
                if (!arena.contains(ground)) {
                    arena.reject("shattered-crown.reject-surface-position", "x", x, "y", center.getBlockY(), "z", z);
                    return null;
                }
                surface.heights.put(key(x, z), ground.getBlockY());
            }
        }
        if (surface.heights.isEmpty()) {
            arena.reject("shattered-crown.reject-no-ground");
            return null;
        }
        return surface;
    }

    static Location column(Location reference, int up, int down) {
        World world = reference.getWorld();
        int x = reference.getBlockX();
        int z = reference.getBlockZ();
        int max = Math.min(world.getMaxHeight() - 2, reference.getBlockY() + up);
        int min = Math.max(world.getMinHeight() + 1, reference.getBlockY() - down);
        for (int y = max; y >= min; y--) {
            if (footing(world, x, y, z)) {
                Location spot = reference.clone();
                spot.setY(y);
                return spot;
            }
        }
        return null;
    }

    private static boolean footing(World world, int x, int y, int z) {
        return world.getBlockAt(x, y - 1, z).getType().isSolid()
                && world.getBlockAt(x, y, z).isEmpty()
                && world.getBlockAt(x, y + 1, z).isEmpty();
    }

    Location project(Location spot) {
        Integer y = heights.get(key(spot.getBlockX(), spot.getBlockZ()));
        if (y == null) {
            return null;
        }
        Location result = spot.clone();
        result.setY(y);
        return result;
    }

    boolean containsHeight(Location spot) {
        Integer y = heights.get(key(spot.getBlockX(), spot.getBlockZ()));
        // Expanded overlap checks may have a cloud center outside the captured footprint.
        return y == null ? Math.abs(spot.getY() - referenceY) <= 9
                : Math.abs(spot.getY() - y) <= 3;
    }

    boolean unchanged() {
        for (var entry : heights.entrySet()) {
            int x = (int) (entry.getKey() >> 32);
            int z = (int) (long) entry.getKey();
            if (!footing(world, x, entry.getValue(), z)) {
                return false;
            }
        }
        return true;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }
}
