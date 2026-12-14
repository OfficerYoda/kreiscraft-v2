package de.kreiscraft.modules.api.stats;

import java.util.Set;

/**
 * Which item and block ids count towards which derived statistic. Ids are namespaced
 * ({@code minecraft:oak_log}). Built from Bukkit's {@code Material} and {@code Tag} data.
 *
 * @param blocks block materials, mined or placed
 * @param edible items that are eaten (cake is not one of them)
 * @param trees log and stem blocks
 * @param ores ore blocks
 */
public record MaterialCatalog(Set<String> blocks, Set<String> edible, Set<String> trees, Set<String> ores) {

    public MaterialCatalog {
        blocks = Set.copyOf(blocks);
        edible = Set.copyOf(edible);
        trees = Set.copyOf(trees);
        ores = Set.copyOf(ores);
    }
}
