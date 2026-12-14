package de.kreiscraft.modules.api.stats;

/**
 * The plain counters read from vanilla statistics, named exactly like the Bukkit
 * {@code Statistic} constants so the Bukkit side can look them up by name. Distance counters carry
 * the {@code DistanceByMode} key they feed.
 */
public enum VanillaStat {
    PLAY_ONE_MINUTE, DEATHS, DAMAGE_DEALT, DAMAGE_TAKEN, DAMAGE_BLOCKED_BY_SHIELD, PLAYER_KILLS, SNEAK_TIME, JUMP, DROP_COUNT, FISH_CAUGHT, RAID_WIN, ANIMALS_BRED, TRADED_WITH_VILLAGER, CHEST_OPENED, ITEM_ENCHANTED, BELL_RING, TARGET_HIT, SLEEP_IN_BED, WALK_ONE_CM(
            "walk"), SPRINT_ONE_CM("sprint"), CROUCH_ONE_CM("crouch"), SWIM_ONE_CM("swim"), WALK_ON_WATER_ONE_CM(
                    "walkOnWater"), WALK_UNDER_WATER_ONE_CM("walkUnderWater"), CLIMB_ONE_CM("climb"), FALL_ONE_CM(
                            "fall"), FLY_ONE_CM("fly"), AVIATE_ONE_CM("elytra"), BOAT_ONE_CM("boat"), MINECART_ONE_CM(
                                    "minecart"), HORSE_ONE_CM("horse"), PIG_ONE_CM("pig"), STRIDER_ONE_CM(
                                            "strider"), HAPPY_GHAST_ONE_CM("happyGhast"), NAUTILUS_ONE_CM("nautilus");

    private final String distanceMode;

    VanillaStat() {
        this(null);
    }

    VanillaStat(String distanceMode) {
        this.distanceMode = distanceMode;
    }

    /** The {@code DistanceByMode} key, or {@code null} when this is not a distance counter. */
    public String distanceMode() {
        return distanceMode;
    }
}
