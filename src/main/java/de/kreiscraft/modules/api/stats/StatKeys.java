package de.kreiscraft.modules.api.stats;

import java.util.List;

/**
 * Keys of the {@code StatValues} object in the API contract, as stored in the {@code stat}
 * table. Values are in API units (blocks, seconds, health points).
 */
public final class StatKeys {

    public static final String PLAYTIME_SECONDS = "playtimeSeconds";
    public static final String DEATHS = "deaths";
    public static final String BLOCKS_MINED = "blocksMined";
    public static final String MOB_KILLS = "mobKills";
    public static final String DISTANCE_BLOCKS = "distanceBlocks";
    public static final String TOTEMS_USED = "totemsUsed";
    public static final String DAMAGE_DEALT = "damageDealt";
    public static final String MEALS_EATEN = "mealsEaten";
    public static final String PLAYER_KILLS = "playerKills";
    public static final String BLOCKS_PLACED = "blocksPlaced";
    public static final String TREES_CHOPPED = "treesChopped";
    public static final String SNEAK_SECONDS = "sneakSeconds";
    public static final String ANIMAL_KILLS = "animalKills";
    public static final String JUMPS = "jumps";
    public static final String ITEMS_CRAFTED = "itemsCrafted";
    public static final String ITEMS_PICKED_UP = "itemsPickedUp";
    public static final String ITEMS_DROPPED = "itemsDropped";
    public static final String FISH_CAUGHT = "fishCaught";
    public static final String DAMAGE_TAKEN = "damageTaken";
    public static final String RAIDS_WON = "raidsWon";
    public static final String ANIMALS_BRED = "animalsBred";
    public static final String VILLAGER_TRADES = "villagerTrades";
    public static final String CHESTS_OPENED = "chestsOpened";
    public static final String ITEMS_ENCHANTED = "itemsEnchanted";
    public static final String BELLS_RUNG = "bellsRung";
    public static final String FALL_DISTANCE_BLOCKS = "fallDistanceBlocks";
    public static final String ORES_MINED = "oresMined";
    public static final String DAMAGE_BLOCKED_BY_SHIELD = "damageBlockedByShield";
    public static final String TARGETS_HIT = "targetsHit";
    public static final String SLEEPS_IN_BED = "sleepsInBed";
    public static final String ELYTRA_DISTANCE_BLOCKS = "elytraDistanceBlocks";

    /** Every {@code StatValues} key, in the order of the contract. */
    public static final List<String> ALL = List.of(PLAYTIME_SECONDS, DEATHS, BLOCKS_MINED, MOB_KILLS,
            DISTANCE_BLOCKS, TOTEMS_USED, DAMAGE_DEALT, MEALS_EATEN, PLAYER_KILLS, BLOCKS_PLACED, TREES_CHOPPED,
            SNEAK_SECONDS, ANIMAL_KILLS, JUMPS, ITEMS_CRAFTED, ITEMS_PICKED_UP, ITEMS_DROPPED, FISH_CAUGHT,
            DAMAGE_TAKEN, RAIDS_WON, ANIMALS_BRED, VILLAGER_TRADES, CHESTS_OPENED, ITEMS_ENCHANTED, BELLS_RUNG,
            FALL_DISTANCE_BLOCKS, ORES_MINED, DAMAGE_BLOCKED_BY_SHIELD, TARGETS_HIT, SLEEPS_IN_BED,
            ELYTRA_DISTANCE_BLOCKS);

    private StatKeys() {}
}
