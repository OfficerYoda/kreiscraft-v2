package de.kreiscraft.modules.shatteredcrown;

import org.bukkit.World;
import org.bukkit.boss.DragonBattle;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.EnderDragon;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;

/** Narrow supported Paper operations absent from MockBukkit. No encounter rules live here. */
@FunctionalInterface
public interface DragonBattleAccess {
    DragonBattle battle(World world);

    default de.kreiscraft.platform.DragonFlightControl controlFlight(EnderDragon dragon, Runnable tick) {
        return new de.kreiscraft.platform.NmsDragonFlight(dragon, tick);
    }

    default void preventDespawn(Mob defender) {
        defender.setRemoveWhenFarAway(false);
    }

    /** Opening equipment policy; keep later-wave and unrelated native pickup behavior unchanged. */
    default void disableEquipmentPickup(Mob defender) {
        defender.setCanPickupItems(false);
    }

    /** Owned Guardian/Blaze ground pursuit; ordinary mobs retain their native goals/navigation. */
    default void prepareRangedDefender(Mob defender) {
        de.kreiscraft.platform.NmsCrownDefenders.prepare(defender);
    }

    /** Warden uses brain memory, unlike ordinary Mob's target field. Never reset its sonic cooldown each tick. */
    default void targetDefender(Mob defender, Player target) {
        if (defender instanceof org.bukkit.entity.PiglinBrute || defender instanceof org.bukkit.entity.Breeze) {
            de.kreiscraft.platform.NmsCrownDefenders.target(defender, target);
            return;
        }
        if (!(defender instanceof org.bukkit.entity.Warden warden)) {
            defender.setTarget(target);
            return;
        }
        if (warden.getTarget() == target) {
            return;
        }
        if (warden.getTarget() != null) {
            warden.clearAnger(warden.getTarget());
        }
        de.kreiscraft.platform.NmsWardenCombat.target(warden, target);
    }

    default void forgetDefenderTarget(Mob defender, Player player) {
        if (player.equals(defender.getTarget())) {
            targetDefender(defender, null);
        }
        if (defender instanceof org.bukkit.entity.Warden warden) {
            warden.clearAnger(player);
        }
    }

    /** Raw native dragon-breath units; retains the separately configured pool/lane/sweep semantics. */
    default void bombardmentDamage(Player player, EnderDragon dragon, double damage) {
        player.damage(damage, DamageSource.builder(DamageType.DRAGON_BREATH)
                .withDirectEntity(dragon).withCausingEntity(dragon).build());
    }

    /** Health points lost by full Protection IV netherite, without Resistance or absorption. */
    default void referenceDamage(Player player, EnderDragon dragon, double healthPoints) {
        if (!Double.isFinite(healthPoints) || healthPoints < 0 || healthPoints > 100) {
            throw new IllegalArgumentException("Reference damage must be 0–100 finite health points");
        }
        // Paper dragon breath bypasses armor, not enchantments: four Protection IV pieces give EPF 16.
        double normal = healthPoints / 0.36;
        double raw = switch (player.getWorld().getDifficulty()) {
            case PEACEFUL -> 0;
            case EASY -> normal <= 2 ? normal : 2 * (normal - 1);
            case NORMAL -> normal;
            case HARD -> normal / 1.5;
        };
        if (raw > 0) {
            bombardmentDamage(player, dragon, raw);
        }
    }

    default void faceWarningToViewer(TextDisplay warning) {
        warning.setBillboard(Display.Billboard.CENTER);
    }

    /** Native sight check for Witch support throws. */
    default boolean hasLineOfSight(Mob viewer, org.bukkit.entity.Entity target) {
        return viewer.hasLineOfSight(target);
    }

    /** Native splash potion launch; {@code setup} runs before the launch and spawn events fire. */
    default void launchSplashPotion(Mob thrower, org.bukkit.util.Vector velocity,
            java.util.function.Consumer<org.bukkit.entity.ThrownPotion> setup) {
        thrower.launchProjectile(org.bukkit.entity.SplashPotion.class, velocity, setup::accept);
    }
}
