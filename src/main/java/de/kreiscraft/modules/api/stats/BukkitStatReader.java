package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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

    /** Raw reading plus the immutable mapper captured on the main thread for off-thread mapping. */
    record RawReading(RawStats raw, StatsMapper mapper) {
    }

    /** Immutable item catalog and mapper captured on the main thread for off-thread offline file reads. */
    record OfflineSchema(Set<String> validItems, StatsMapper mapper) {
    }

    /** Resolves and returns the immutable schema needed to read offline stats JSON off-thread. Call on the main thread. */
    OfflineSchema offlineSchema() {
        Resolved r = resolved();
        return new OfflineSchema(r.validItemIds, r.mapper);
    }

    /** Reads and maps one player's statistics. Call on the main thread. */
    StatsReading read(OfflinePlayer player) {
        RawReading reading = readRaw(player);
        return reading.mapper().map(reading.raw());
    }

    /** Reads one player's raw vanilla statistics without running {@link StatsMapper#map}. Call on the main thread. */
    RawReading readRaw(OfflinePlayer player) {
        Resolved r = resolved();
        RawStats.Builder raw = RawStats.builder();
        for (int i = 0; i < r.counterKeys.length; i++) {
            raw.count(r.counterKeys[i], player.getStatistic(r.counterStats[i]));
        }
        for (int i = 0; i < r.blocks.length; i++) {
            raw.mined(r.blockIds[i], player.getStatistic(Statistic.MINE_BLOCK, r.blocks[i]));
        }
        for (int i = 0; i < r.usedItems.length; i++) {
            raw.used(r.usedItemIds[i], player.getStatistic(Statistic.USE_ITEM, r.usedItems[i]));
        }
        for (int i = 0; i < r.items.length; i++) {
            String id = r.itemIds[i];
            Material material = r.items[i];
            raw.crafted(id, player.getStatistic(Statistic.CRAFT_ITEM, material));
            raw.pickedUp(id, player.getStatistic(Statistic.PICKUP, material));
        }
        for (int i = 0; i < r.entities.length; i++) {
            raw.killed(r.entityIds[i], killed(player, r.entities[i]));
        }
        return new RawReading(raw.build(), r.mapper);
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
        List<VanillaStat> counterKeys = new ArrayList<>();
        List<Statistic> counterStats = new ArrayList<>();
        for (VanillaStat stat : VanillaStat.values()) {
            try {
                counterStats.add(Statistic.valueOf(stat.name()));
                counterKeys.add(stat);
            } catch (IllegalArgumentException e) {
                // Not in this server version: reads as zero.
            }
        }

        List<Material> blocks = new ArrayList<>();
        List<String> blockIdList = new ArrayList<>();
        List<Material> items = new ArrayList<>();
        List<String> itemIdList = new ArrayList<>();
        List<Material> usedItems = new ArrayList<>();
        List<String> usedItemIdList = new ArrayList<>();
        Set<String> blockIds = new HashSet<>();
        Set<String> edibleIds = new HashSet<>();
        for (Material material : Material.values()) {
            if (material.isLegacy() || material.isAir()) {
                continue;
            }
            String id = material.getKey().toString();
            if (material.isBlock()) {
                blocks.add(material);
                blockIdList.add(id);
                blockIds.add(id);
            }
            if (material.isItem()) {
                items.add(material);
                itemIdList.add(id);
                boolean edible = material.isEdible();
                if (edible) {
                    edibleIds.add(id);
                }
                if (edible || material.isBlock() || id.equals(StatsMapper.TOTEM)) {
                    usedItems.add(material);
                    usedItemIdList.add(id);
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
        List<String> entityIdList = new ArrayList<>();
        Set<String> queried = new HashSet<>(hostile);
        queried.addAll(configuredPassive);
        for (String id : queried) {
            NamespacedKey key = NamespacedKey.fromString(id);
            EntityType type = key == null ? null : Registry.ENTITY_TYPE.get(key);
            if (type != null) {
                entities.add(type);
                entityIdList.add(type.getKey().toString());
            }
        }
        return new Resolved(
                counterKeys.toArray(VanillaStat[]::new),
                counterStats.toArray(Statistic[]::new),
                blocks.toArray(Material[]::new),
                blockIdList.toArray(String[]::new),
                items.toArray(Material[]::new),
                itemIdList.toArray(String[]::new),
                Set.copyOf(itemIdList),
                usedItems.toArray(Material[]::new),
                usedItemIdList.toArray(String[]::new),
                entities.toArray(EntityType[]::new),
                entityIdList.toArray(String[]::new),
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

    private record Resolved(VanillaStat[] counterKeys, Statistic[] counterStats, Material[] blocks, String[] blockIds,
            Material[] items, String[] itemIds, Set<String> validItemIds, Material[] usedItems, String[] usedItemIds,
            EntityType[] entities, String[] entityIds, StatsMapper mapper) {
    }
}
