package de.kreiscraft.modules.api.stats;

import java.util.List;
import java.util.UUID;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * {@code modules.api.stats}. Changes need a server restart.
 *
 * @param enabled turns the whole feature off; the database is then never opened
 * @param refreshSeconds how often online players are re-read
 * @param batchSize players read per tick during a full sweep
 * @param sweepHours how often every known player is re-read
 * @param exclude players left out of every stat, rank and event
 * @param passiveAnimals entity type keys counted as {@code animalKills}
 */
@ConfigSerializable
public record StatsConfig(Boolean enabled, int refreshSeconds, int batchSize, int sweepHours, List<UUID> exclude,
        List<String> passiveAnimals) {

    static final List<String> DEFAULT_PASSIVE_ANIMALS = List.of("armadillo", "axolotl", "bee", "camel", "cat",
            "chicken", "cow", "donkey", "fox", "frog", "goat", "hoglin", "horse", "llama", "mooshroom", "mule",
            "nautilus", "ocelot", "panda", "pig", "rabbit", "sheep", "sniffer", "strider", "trader_llama",
            "turtle", "wolf");

    public StatsConfig {
        if (enabled == null) {
            enabled = true;
        }
        if (refreshSeconds <= 0) {
            refreshSeconds = 60;
        }
        if (batchSize <= 0) {
            batchSize = 5;
        }
        if (sweepHours <= 0) {
            sweepHours = 24;
        }
        exclude = exclude == null ? List.of() : List.copyOf(exclude);
        passiveAnimals = passiveAnimals == null || passiveAnimals.isEmpty() ? DEFAULT_PASSIVE_ANIMALS
                : List.copyOf(passiveAnimals);
    }
}
