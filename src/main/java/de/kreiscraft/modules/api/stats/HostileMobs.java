package de.kreiscraft.modules.api.stats;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The entity types counted as {@code mobKills}: the monsters of the vanilla "Monster Hunter"
 * advancement. Read from the advancement's criteria at runtime so it follows the server version,
 * with the 26.x list as fallback.
 */
public final class HostileMobs {

    /** The 42 monsters of "Monster Hunter" in the 26.x wiki. */
    static final Set<String> FALLBACK = ids(List.of("blaze", "bogged", "breeze", "camel_husk", "cave_spider",
            "creaking", "creeper", "drowned", "elder_guardian", "ender_dragon", "enderman", "endermite", "evoker",
            "frostbite", "ghast", "guardian", "hoglin", "husk", "magma_cube", "parched", "phantom", "piglin",
            "piglin_brute", "pillager", "ravager", "shulker", "silverfish", "skeleton", "slime", "spider", "stray",
            "vex", "vindicator", "witch", "wither", "wither_skeleton", "zoglin", "zombie", "zombie_horse",
            "zombie_nautilus", "zombie_villager", "zombified_piglin"));

    private HostileMobs() {}

    /** The monsters named by the advancement's criteria, or the fallback when there are none. */
    public static Set<String> fromCriteria(Collection<String> criteria) {
        Set<String> found = ids(criteria == null ? List.of() : criteria);
        return found.isEmpty() ? FALLBACK : found;
    }

    /** Namespaces a key: {@code trader_llama} becomes {@code minecraft:trader_llama}. */
    public static String id(String key) {
        String lower = key.strip().toLowerCase(Locale.ROOT);
        return lower.contains(":") ? lower : "minecraft:" + lower;
    }

    /** Namespaces every key, dropping blanks. */
    public static Set<String> ids(Collection<String> keys) {
        Set<String> out = new LinkedHashSet<>();
        for (String key : keys) {
            if (key != null && !key.isBlank()) {
                out.add(id(key));
            }
        }
        return Set.copyOf(out);
    }
}
