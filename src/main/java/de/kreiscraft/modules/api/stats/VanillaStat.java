package de.kreiscraft.modules.api.stats;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The plain counters read from vanilla statistics, named exactly like the Bukkit
 * {@code Statistic} constants so the Bukkit side can look them up by name. Distance counters carry
 * the {@code DistanceByMode} key they feed, and every constant knows its {@code minecraft:custom}
 * JSON key (which differs from the Bukkit name for a handful of legacy-named constants).
 */
public enum VanillaStat {
    PLAY_ONE_MINUTE("minecraft:play_time",
            null), DEATHS, DAMAGE_DEALT, DAMAGE_TAKEN, DAMAGE_BLOCKED_BY_SHIELD, PLAYER_KILLS, SNEAK_TIME, JUMP, DROP_COUNT(
                    "minecraft:drop", null), FISH_CAUGHT, RAID_WIN, ANIMALS_BRED, TRADED_WITH_VILLAGER, CHEST_OPENED(
                            "minecraft:open_chest", null), ITEM_ENCHANTED("minecraft:enchant_item",
                                    null), BELL_RING, TARGET_HIT, SLEEP_IN_BED, WALK_ONE_CM(
                                            "walk"), SPRINT_ONE_CM("sprint"), CROUCH_ONE_CM("crouch"), SWIM_ONE_CM(
                                                    "swim"), WALK_ON_WATER_ONE_CM(
                                                            "walkOnWater"), WALK_UNDER_WATER_ONE_CM(
                                                                    "walkUnderWater"), CLIMB_ONE_CM(
                                                                            "climb"), FALL_ONE_CM("fall"), FLY_ONE_CM(
                                                                                    "fly"), AVIATE_ONE_CM(
                                                                                            "elytra"), BOAT_ONE_CM(
                                                                                                    "boat"), MINECART_ONE_CM(
                                                                                                            "minecart"), HORSE_ONE_CM(
                                                                                                                    "horse"), PIG_ONE_CM(
                                                                                                                            "pig"), STRIDER_ONE_CM(
                                                                                                                                    "strider"), HAPPY_GHAST_ONE_CM(
                                                                                                                                            "happyGhast"), NAUTILUS_ONE_CM(
                                                                                                                                                    "nautilus");

    private static final Map<String, VanillaStat> BY_JSON_KEY;

    static {
        Map<String, VanillaStat> map = new HashMap<>();
        for (VanillaStat stat : values()) {
            map.put(stat.jsonKey(), stat);
        }
        BY_JSON_KEY = Map.copyOf(map);
    }

    private final String jsonKey;
    private final String distanceMode;

    VanillaStat() {
        this(null, null);
    }

    VanillaStat(String distanceMode) {
        this(null, distanceMode);
    }

    VanillaStat(String jsonKey, String distanceMode) {
        this.jsonKey = jsonKey != null ? jsonKey : "minecraft:" + name().toLowerCase(Locale.ROOT);
        this.distanceMode = distanceMode;
    }

    /** The {@code minecraft:custom} key used inside vanilla {@code <uuid>.json} files. */
    public String jsonKey() {
        return jsonKey;
    }

    /** The {@code DistanceByMode} key, or {@code null} when this is not a distance counter. */
    public String distanceMode() {
        return distanceMode;
    }

    /** Looks up a stat by its {@code minecraft:custom} JSON key, or {@code null} if not tracked. */
    public static VanillaStat fromJsonKey(String key) {
        return BY_JSON_KEY.get(key);
    }
}
