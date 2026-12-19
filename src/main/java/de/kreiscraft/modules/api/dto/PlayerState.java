package de.kreiscraft.modules.api.dto;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

/** Shared main-thread snapshot for REST and the scene stream. */
public record PlayerState(String playerId, String playerName, boolean isInvisible,
        boolean isPumpkinWorn, double health, double maxHealth, double absorption,
        List<String> effects, int level) {

    public static PlayerState snapshot(Player player) {
        List<String> effects = null;
        if (player.isFrozen()) {
            effects = addEffect(effects, "freezing");
        }
        if (player.hasPotionEffect(PotionEffectType.WITHER)) {
            effects = addEffect(effects, "wither");
        }
        if (player.hasPotionEffect(PotionEffectType.POISON)) {
            effects = addEffect(effects, "poison");
        }
        if (player.getFireTicks() > 0) {
            effects = addEffect(effects, "burning");
        }
        var maximum = player.getAttribute(Attribute.MAX_HEALTH);
        var helmet = player.getInventory().getHelmet();
        return new PlayerState(player.getUniqueId().toString(), player.getName(),
                player.isInvisible() || player.hasPotionEffect(PotionEffectType.INVISIBILITY),
                helmet != null && helmet.getType() == Material.CARVED_PUMPKIN,
                player.getHealth(), maximum == null ? 20.0 : maximum.getValue(),
                player.getAbsorptionAmount(), effects == null ? List.of() : List.copyOf(effects), player.getLevel());
    }

    private static List<String> addEffect(List<String> effects, String name) {
        List<String> target = effects == null ? new ArrayList<>(4) : effects;
        target.add(name);
        return target;
    }

    public String fireState() {
        return effects.contains("burning") ? (health <= 6 ? "firepanic" : "onfire") : "none";
    }
}
