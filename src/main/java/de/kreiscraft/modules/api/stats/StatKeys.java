package de.kreiscraft.modules.api.stats;

/**
 * Keys of the {@code StatValues} object in the API contract, as stored in the {@code stat}
 * table. Values are in API units (blocks, seconds, health points).
 */
public final class StatKeys {

    public static final String PLAYTIME_SECONDS = "playtimeSeconds";
    public static final String DEATHS = "deaths";

    private StatKeys() {}
}
