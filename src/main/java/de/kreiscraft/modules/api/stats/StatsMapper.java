package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns {@link RawStats} into the API's numbers and favourites. Free of Bukkit so every unit
 * conversion and derivation is unit-testable.
 */
public final class StatsMapper {

    static final int FAVOURITES = 5;
    static final String TOTEM = "minecraft:totem_of_undying";

    private static final double TICKS_PER_SECOND = 20.0;
    private static final double CM_PER_BLOCK = 100.0;
    private static final double TENTHS_PER_POINT = 10.0;

    private static final Comparator<Tally> MOST_FIRST = Comparator.comparingLong(Tally::count).reversed()
            .thenComparing(Tally::id);

    private final MaterialCatalog catalog;
    private final Set<String> hostile;
    private final Set<String> passive;

    /**
     * @param hostile namespaced entity ids counted as {@code mobKills}
     * @param passive namespaced entity ids counted as {@code animalKills}
     */
    public StatsMapper(MaterialCatalog catalog, Set<String> hostile, Set<String> passive) {
        this.catalog = catalog;
        this.hostile = Set.copyOf(hostile);
        this.passive = Set.copyOf(passive);
    }

    /** Maps a reading. {@code bred} is not part of it: it is tracked by the plugin, not vanilla. */
    public StatsReading map(RawStats raw) {
        Map<String, Double> distances = new LinkedHashMap<>();
        double distanceBlocks = 0;
        for (VanillaStat stat : VanillaStat.values()) {
            if (stat.distanceMode() != null) {
                double blocks = raw.counter(stat) / CM_PER_BLOCK;
                distances.put(stat.distanceMode(), blocks);
                distanceBlocks += blocks;
            }
        }

        Map<String, Double> stats = new LinkedHashMap<>();
        stats.put(StatKeys.PLAYTIME_SECONDS, seconds(raw, VanillaStat.PLAY_ONE_MINUTE));
        stats.put(StatKeys.DEATHS, count(raw, VanillaStat.DEATHS));
        stats.put(StatKeys.BLOCKS_MINED, (double) sum(raw.mined(), catalog.blocks()));
        stats.put(StatKeys.MOB_KILLS, (double) sum(raw.killed(), hostile));
        stats.put(StatKeys.DISTANCE_BLOCKS, distanceBlocks);
        stats.put(StatKeys.TOTEMS_USED, (double) raw.used().getOrDefault(TOTEM, 0L));
        stats.put(StatKeys.DAMAGE_DEALT, points(raw, VanillaStat.DAMAGE_DEALT));
        stats.put(StatKeys.MEALS_EATEN, (double) sum(raw.used(), catalog.edible()));
        stats.put(StatKeys.PLAYER_KILLS, count(raw, VanillaStat.PLAYER_KILLS));
        stats.put(StatKeys.BLOCKS_PLACED, (double) sum(raw.used(), catalog.blocks()));
        stats.put(StatKeys.TREES_CHOPPED, (double) sum(raw.mined(), catalog.trees()));
        stats.put(StatKeys.SNEAK_SECONDS, seconds(raw, VanillaStat.SNEAK_TIME));
        stats.put(StatKeys.ANIMAL_KILLS, (double) sum(raw.killed(), passive));
        stats.put(StatKeys.JUMPS, count(raw, VanillaStat.JUMP));
        stats.put(StatKeys.ITEMS_CRAFTED, (double) sumAll(raw.crafted()));
        stats.put(StatKeys.ITEMS_PICKED_UP, (double) sumAll(raw.pickedUp()));
        stats.put(StatKeys.ITEMS_DROPPED, count(raw, VanillaStat.DROP_COUNT));
        stats.put(StatKeys.FISH_CAUGHT, count(raw, VanillaStat.FISH_CAUGHT));
        stats.put(StatKeys.DAMAGE_TAKEN, points(raw, VanillaStat.DAMAGE_TAKEN));
        stats.put(StatKeys.RAIDS_WON, count(raw, VanillaStat.RAID_WIN));
        stats.put(StatKeys.ANIMALS_BRED, count(raw, VanillaStat.ANIMALS_BRED));
        stats.put(StatKeys.VILLAGER_TRADES, count(raw, VanillaStat.TRADED_WITH_VILLAGER));
        stats.put(StatKeys.CHESTS_OPENED, count(raw, VanillaStat.CHEST_OPENED));
        stats.put(StatKeys.ITEMS_ENCHANTED, count(raw, VanillaStat.ITEM_ENCHANTED));
        stats.put(StatKeys.BELLS_RUNG, count(raw, VanillaStat.BELL_RING));
        stats.put(StatKeys.FALL_DISTANCE_BLOCKS, distances.get("fall"));
        stats.put(StatKeys.ORES_MINED, (double) sum(raw.mined(), catalog.ores()));
        stats.put(StatKeys.DAMAGE_BLOCKED_BY_SHIELD, points(raw, VanillaStat.DAMAGE_BLOCKED_BY_SHIELD));
        stats.put(StatKeys.TARGETS_HIT, count(raw, VanillaStat.TARGET_HIT));
        stats.put(StatKeys.SLEEPS_IN_BED, count(raw, VanillaStat.SLEEP_IN_BED));
        stats.put(StatKeys.ELYTRA_DISTANCE_BLOCKS, distances.get("elytra"));

        Map<String, List<Tally>> tallies = new LinkedHashMap<>();
        tallies.put(Tallies.MINED, top(raw.mined(), catalog.blocks()));
        tallies.put(Tallies.PLACED, top(raw.used(), catalog.blocks()));
        tallies.put(Tallies.KILLED, top(raw.killed(), hostile));
        return new StatsReading(stats, distances, tallies);
    }

    private static double count(RawStats raw, VanillaStat stat) {
        return raw.counter(stat);
    }

    private static double seconds(RawStats raw, VanillaStat stat) {
        return raw.counter(stat) / TICKS_PER_SECOND;
    }

    private static double points(RawStats raw, VanillaStat stat) {
        return raw.counter(stat) / TENTHS_PER_POINT;
    }

    private static long sum(Map<String, Long> counts, Set<String> ids) {
        long total = 0;
        for (Map.Entry<String, Long> e : counts.entrySet()) {
            if (ids.contains(e.getKey())) {
                total += e.getValue();
            }
        }
        return total;
    }

    private static long sumAll(Map<String, Long> counts) {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    private static List<Tally> top(Map<String, Long> counts, Set<String> ids) {
        List<Tally> all = new ArrayList<>();
        for (Map.Entry<String, Long> e : counts.entrySet()) {
            if (ids.contains(e.getKey()) && e.getValue() > 0) {
                all.add(new Tally(e.getKey(), displayName(e.getKey()), e.getValue()));
            }
        }
        all.sort(MOST_FIRST);
        return List.copyOf(all.subList(0, Math.min(FAVOURITES, all.size())));
    }

    /** {@code minecraft:magma_cube} becomes {@code Magma Cube}. */
    static String displayName(String id) {
        String key = id.substring(id.indexOf(':') + 1);
        StringBuilder out = new StringBuilder();
        for (String word : key.split("_")) {
            if (word.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(word.substring(0, 1).toUpperCase(Locale.ROOT)).append(word.substring(1));
        }
        return out.toString();
    }
}
