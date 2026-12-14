package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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

    private final Set<Combination> unsupported = new HashSet<>();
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
                case BLOCK -> blocks.forEach(material -> wipeMaterial(player, statistic, material));
                case ITEM -> items.forEach(material -> wipeMaterial(player, statistic, material));
                case ENTITY -> entities.forEach(type -> wipeEntity(player, statistic, type));
                default -> {
                }
            }
        }
    }

    private void wipeMaterial(Player player, Statistic statistic, Material material) {
        Combination key = new Combination(statistic, material);
        if (unsupported.contains(key)) {
            return;
        }
        try {
            if (player.getStatistic(statistic, material) != 0) {
                player.setStatistic(statistic, material, 0);
            }
        } catch (IllegalArgumentException e) {
            unsupported.add(key);
        }
    }

    private void wipeEntity(Player player, Statistic statistic, EntityType type) {
        Combination key = new Combination(statistic, type);
        if (unsupported.contains(key)) {
            return;
        }
        try {
            if (player.getStatistic(statistic, type) != 0) {
                player.setStatistic(statistic, type, 0);
            }
        } catch (IllegalArgumentException e) {
            unsupported.add(key);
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

    private record Combination(Statistic statistic, Object qualifier) {
    }
}
