package de.kreiscraft.modules.api.stats;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * One player's vanilla statistics exactly as stored (ticks, centimetres, tenths of health), free
 * of Bukkit. Maps hold only non-zero entries; ids are namespaced ({@code minecraft:stone}).
 *
 * @param counters plain counters
 * @param mined {@code MINE_BLOCK} per block
 * @param used {@code USE_ITEM} per item
 * @param crafted {@code CRAFT_ITEM} per item
 * @param pickedUp {@code PICKUP} per item
 * @param killed {@code KILL_ENTITY} per entity type
 */
public record RawStats(Map<VanillaStat, Long> counters, Map<String, Long> mined, Map<String, Long> used,
        Map<String, Long> crafted, Map<String, Long> pickedUp, Map<String, Long> killed) {

    public RawStats {
        counters = Map.copyOf(counters);
        mined = Map.copyOf(mined);
        used = Map.copyOf(used);
        crafted = Map.copyOf(crafted);
        pickedUp = Map.copyOf(pickedUp);
        killed = Map.copyOf(killed);
    }

    public long counter(VanillaStat stat) {
        return counters.getOrDefault(stat, 0L);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Collects values; zero values are dropped. */
    public static final class Builder {

        private final Map<VanillaStat, Long> counters = new EnumMap<>(VanillaStat.class);
        private final Map<String, Long> mined = new HashMap<>();
        private final Map<String, Long> used = new HashMap<>();
        private final Map<String, Long> crafted = new HashMap<>();
        private final Map<String, Long> pickedUp = new HashMap<>();
        private final Map<String, Long> killed = new HashMap<>();

        public Builder count(VanillaStat stat, long value) {
            put(counters, stat, value);
            return this;
        }

        public Builder mined(String id, long value) {
            put(mined, id, value);
            return this;
        }

        public Builder used(String id, long value) {
            put(used, id, value);
            return this;
        }

        public Builder crafted(String id, long value) {
            put(crafted, id, value);
            return this;
        }

        public Builder pickedUp(String id, long value) {
            put(pickedUp, id, value);
            return this;
        }

        public Builder killed(String id, long value) {
            put(killed, id, value);
            return this;
        }

        public RawStats build() {
            return new RawStats(counters, mined, used, crafted, pickedUp, killed);
        }

        private static <K> void put(Map<K, Long> map, K key, long value) {
            if (value > 0) {
                map.put(key, value);
            }
        }
    }
}
