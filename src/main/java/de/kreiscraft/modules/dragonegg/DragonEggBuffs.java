package de.kreiscraft.modules.dragonegg;

import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Direct inventory only: never cursor, open inventories, or nested container contents. Call each
 * five seconds; stopping updates lets leases expire within 200 game ticks, including after login if saved
 * while offline. No effect ownership guesses or destructive removal of vanilla hidden chains.
 */
public final class DragonEggBuffs {
    private final DragonEggTracker tracker;

    public DragonEggBuffs(DragonEggTracker tracker) {
        this.tracker = tracker;
    }

    public void update(Player player) {
        if (!player.isOnline() || player.isDead() || !tracker.hasActiveIdentity()) {
            return;
        }
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (tracker.isTrackedEgg(inventory.getItem(slot))) {
                apply(player, PotionEffectType.STRENGTH, 0);
                apply(player, PotionEffectType.HASTE, 1);
                return;
            }
        }
    }

    private void apply(Player player, PotionEffectType type, int amplifier) {
        PotionEffect existing = player.getPotionEffect(type);
        if (existing == null || existing.getAmplifier() < amplifier
                || (existing.getAmplifier() == amplifier && !existing.isInfinite() && existing.getDuration() < 200)) {
            // ponytail: renew ten-second leases; never downgrade stronger effects or shorten equal ones.
            // Vanilla retains weaker hidden effects; explicit removal would delete that chain too.
            player.addPotionEffect(new PotionEffect(type, 200, amplifier, true, false, false));
        }
    }
}
