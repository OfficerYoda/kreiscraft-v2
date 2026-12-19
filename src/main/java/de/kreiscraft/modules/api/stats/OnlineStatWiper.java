package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

/**
 * Sets every vanilla statistic of an online player to zero: the untyped ones plus every block,
 * item and entity variant. Only non-zero values are written. Call on the main thread; the
 * material and entity lists are resolved on the first use because their registries are not ready
 * when the plugin enables.
 */
final class OnlineStatWiper {

    private final Map<Statistic, Set<Material>> unsupportedMaterials = new EnumMap<>(Statistic.class);
    private final Map<Statistic, Set<EntityType>> unsupportedEntities = new EnumMap<>(Statistic.class);
    private List<Material> blocks;
    private List<Material> items;
    private List<EntityType> entities;

    void wipe(Player player) {
        resolve();
        for (Statistic statistic : Statistic.values()) {
            switch (statistic.getType()) {
                case UNTYPED -> {
                    if (player.getStatistic(statistic) != 0) {
                        player.setStatistic(statistic, 0);
                    }
                }
                case BLOCK -> wipeMaterials(player, statistic, blocks);
                case ITEM -> wipeMaterials(player, statistic, items);
                case ENTITY -> wipeEntities(player, statistic, entities);
                default -> {
                }
            }
        }
    }

    private void wipeMaterials(Player player, Statistic statistic, List<Material> materials) {
        Set<Material> skipped = unsupportedMaterials.get(statistic);
        for (Material material : materials) {
            if (skipped != null && skipped.contains(material)) {
                continue;
            }
            try {
                if (player.getStatistic(statistic, material) != 0) {
                    player.setStatistic(statistic, material, 0);
                }
            } catch (IllegalArgumentException e) {
                if (skipped == null) {
                    skipped = EnumSet.noneOf(Material.class);
                    unsupportedMaterials.put(statistic, skipped);
                }
                skipped.add(material);
            }
        }
    }

    private void wipeEntities(Player player, Statistic statistic, List<EntityType> types) {
        Set<EntityType> skipped = unsupportedEntities.get(statistic);
        for (EntityType type : types) {
            if (skipped != null && skipped.contains(type)) {
                continue;
            }
            try {
                if (player.getStatistic(statistic, type) != 0) {
                    player.setStatistic(statistic, type, 0);
                }
            } catch (IllegalArgumentException e) {
                if (skipped == null) {
                    skipped = EnumSet.noneOf(EntityType.class);
                    unsupportedEntities.put(statistic, skipped);
                }
                skipped.add(type);
            }
        }
    }

    private void resolve() {
        if (blocks != null) {
            return;
        }
        List<Material> blockList = new ArrayList<>();
        List<Material> itemList = new ArrayList<>();
        for (Material material : Material.values()) {
            if (material.isLegacy() || material.isAir()) {
                continue;
            }
            if (material.isBlock()) {
                blockList.add(material);
            }
            if (material.isItem()) {
                itemList.add(material);
            }
        }
        List<EntityType> entityList = new ArrayList<>();
        for (EntityType type : EntityType.values()) {
            if (type != EntityType.UNKNOWN) {
                entityList.add(type);
            }
        }
        this.items = itemList;
        this.entities = entityList;
        this.blocks = blockList;
    }
}
