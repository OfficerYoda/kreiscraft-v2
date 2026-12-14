package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.Statistic;
import org.bukkit.Tag;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.EntityType;

/**
 * Reads vanilla statistics through Bukkit into {@link RawStats} and maps them. The material,
 * tag and advancement data is resolved on the first read, on the main thread, because those
 * registries are not ready when the plugin enables.
 */
final class BukkitStatReader {

    private static final String KILL_A_MOB = "adventure/kill_a_mob";
    private static final List<String> ORE_TAGS = List.of("coal_ores", "copper_ores", "diamond_ores", "emerald_ores",
            "gold_ores", "iron_ores", "lapis_ores", "redstone_ores");
    private static final List<String> TREE_TAGS = List.of("logs", "crimson_stems", "warped_stems");
    private static final List<Material> EXTRA_ORES = List.of(Material.NETHER_QUARTZ_ORE, Material.NETHER_GOLD_ORE,
            Material.ANCIENT_DEBRIS);

    private final Server server;
    private final Set<String> configuredPassive;
    private Resolved resolved;

    BukkitStatReader(Server server, StatsConfig config) {
        this.server = server;
        this.configuredPassive = HostileMobs.ids(config.passiveAnimals());
    }

    /** Reads and maps one player's statistics. Call on the main thread. */
    StatsReading read(OfflinePlayer player) {
        Resolved r = resolved();
        RawStats.Builder raw = RawStats.builder();
        for (Map.Entry<VanillaStat, Statistic> e : r.counters.entrySet()) {
            raw.count(e.getKey(), player.getStatistic(e.getValue()));
        }
        for (Material material : r.blocks) {
            raw.mined(r.id(material), player.getStatistic(Statistic.MINE_BLOCK, material));
        }
        for (Material material : r.usedItems) {
            raw.used(r.id(material), player.getStatistic(Statistic.USE_ITEM, material));
        }
        for (Material material : r.items) {
            raw.crafted(r.id(material), player.getStatistic(Statistic.CRAFT_ITEM, material));
            raw.pickedUp(r.id(material), player.getStatistic(Statistic.PICKUP, material));
        }
        for (EntityType type : r.entities) {
            raw.killed(type.getKey().toString(), killed(player, type));
        }
        return r.mapper.map(raw.build());
    }

    private static int killed(OfflinePlayer player, EntityType type) {
        try {
            return player.getStatistic(Statistic.KILL_ENTITY, type);
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    private Resolved resolved() {
        if (resolved == null) {
            resolved = resolve();
        }
        return resolved;
    }

    private Resolved resolve() {
        Map<VanillaStat, Statistic> counters = new EnumMap<>(VanillaStat.class);
        for (VanillaStat stat : VanillaStat.values()) {
            try {
                counters.put(stat, Statistic.valueOf(stat.name()));
            } catch (IllegalArgumentException e) {
                // Not in this server version: reads as zero.
            }
        }

        List<Material> blocks = new ArrayList<>();
        List<Material> items = new ArrayList<>();
        List<Material> usedItems = new ArrayList<>();
        Set<String> blockIds = new HashSet<>();
        Set<String> edibleIds = new HashSet<>();
        for (Material material : Material.values()) {
            if (material.isLegacy() || material.isAir()) {
                continue;
            }
            String id = material.getKey().toString();
            if (material.isBlock()) {
                blocks.add(material);
                blockIds.add(id);
            }
            if (material.isItem()) {
                items.add(material);
                boolean edible = material.isEdible();
                if (edible) {
                    edibleIds.add(id);
                }
                if (edible || material.isBlock() || id.equals(StatsMapper.TOTEM)) {
                    usedItems.add(material);
                }
            }
        }

        Set<String> trees = tagged(TREE_TAGS);
        Set<String> ores = tagged(ORE_TAGS);
        for (Material material : EXTRA_ORES) {
            ores.add(material.getKey().toString());
        }
        MaterialCatalog catalog = new MaterialCatalog(blockIds, edibleIds, trees, ores);

        Set<String> hostile = hostileIds();
        List<EntityType> entities = new ArrayList<>();
        Set<String> queried = new HashSet<>(hostile);
        queried.addAll(configuredPassive);
        for (String id : queried) {
            NamespacedKey key = NamespacedKey.fromString(id);
            EntityType type = key == null ? null : Registry.ENTITY_TYPE.get(key);
            if (type != null) {
                entities.add(type);
            }
        }
        return new Resolved(counters, blocks, items, usedItems, entities,
                new StatsMapper(catalog, hostile, configuredPassive));
    }

    private Set<String> hostileIds() {
        Advancement advancement = server.getAdvancement(NamespacedKey.minecraft(KILL_A_MOB));
        return HostileMobs.fromCriteria(advancement == null ? null : advancement.getCriteria());
    }

    private Set<String> tagged(List<String> tagNames) {
        Set<String> ids = new HashSet<>();
        for (String name : tagNames) {
            Tag<Material> tag = server.getTag(Tag.REGISTRY_BLOCKS, NamespacedKey.minecraft(name), Material.class);
            if (tag != null) {
                for (Material material : tag.getValues()) {
                    ids.add(material.getKey().toString());
                }
            }
        }
        return ids;
    }

    private record Resolved(Map<VanillaStat, Statistic> counters, List<Material> blocks, List<Material> items,
            List<Material> usedItems, List<EntityType> entities, StatsMapper mapper) {

        String id(Material material) {
            return material.getKey().toString();
        }
    }
}
