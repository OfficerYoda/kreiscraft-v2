package de.kreiscraft.modules.shatteredcrown;

import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Witch;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Raid-style Witch support for fellow defenders: fire resistance first, then healing, then regeneration. */
final class CrownWitches {
    static final NamespacedKey SUPPORT = new NamespacedKey("kreiscraft", "crown_support_potion");
    /** Native fire-immune species never need fire resistance. */
    private static final Set<EntityType> FIRE_IMMUNE = EnumSet.of(EntityType.BLAZE, EntityType.WITHER,
            EntityType.WITHER_SKELETON, EntityType.WARDEN, EntityType.ZOMBIFIED_PIGLIN, EntityType.MAGMA_CUBE,
            EntityType.GHAST, EntityType.STRIDER, EntityType.ENDER_DRAGON);

    enum Kind {
        FIRE_RESISTANCE, HEALING, REGENERATION
    }

    record Choice(Mob target, Kind kind) {
    }

    private CrownWitches() {
    }

    /** The neediest fellow defender in range, by potion priority and then distance. */
    static Optional<Choice> choose(Witch witch, Collection<? extends Mob> allies,
            ShatteredCrownConfig.WitchSupport settings, DragonBattleAccess battles) {
        double range = settings.rangeBlocks() * settings.rangeBlocks();
        var nearby = allies.stream()
                .filter(ally -> ally != witch && ally.isValid() && !ally.isDead() && !(ally instanceof EnderDragon)
                        && ally.getWorld().equals(witch.getWorld())
                        && ally.getLocation().distanceSquared(witch.getLocation()) <= range)
                .sorted(Comparator.comparingDouble(ally -> ally.getLocation().distanceSquared(witch.getLocation())))
                .toList();
        for (Kind kind : Kind.values()) {
            Predicate<Mob> needs = switch (kind) {
                case FIRE_RESISTANCE -> CrownWitches::burning;
                case HEALING -> ally -> ally.getHealth() <= settings.healThresholdHealth()
                        && !Tag.ENTITY_TYPES_INVERTED_HEALING_AND_HARM.isTagged(ally.getType());
                case REGENERATION -> ally -> ally.getHealth() < maxHealth(ally)
                        && !Tag.ENTITY_TYPES_UNDEAD.isTagged(ally.getType())
                        && !ally.hasPotionEffect(PotionEffectType.REGENERATION);
            };
            for (Mob ally : nearby) {
                if (needs.test(ally) && battles.hasLineOfSight(witch, ally)) {
                    return Optional.of(new Choice(ally, kind));
                }
            }
        }
        return Optional.empty();
    }

    /** Vanilla Witch aim and sound; the potion is tagged before its launch and spawn events fire. */
    static void throwAt(Witch witch, Choice choice, ShatteredCrownConfig.WitchSupport settings,
            DragonBattleAccess battles) {
        Mob target = choice.target();
        Vector motion = target.getVelocity();
        double dx = target.getX() + motion.getX() - witch.getX();
        double dy = target.getEyeLocation().getY() - 1.1 - witch.getY();
        double dz = target.getZ() + motion.getZ() - witch.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        Vector velocity = new Vector(dx, dy + horizontal * 0.2, dz);
        velocity = velocity.lengthSquared() == 0 ? new Vector(0, 0.75, 0) : velocity.normalize().multiply(0.75);
        ItemStack item = potion(choice.kind(), settings);
        witch.swingMainHand();
        battles.launchSplashPotion(witch, velocity, potion -> {
            potion.getPersistentDataContainer().set(SUPPORT, PersistentDataType.BYTE, (byte) 1);
            potion.setItem(item);
        });
        witch.getWorld().playSound(witch.getLocation(), Sound.ENTITY_WITCH_THROW, 1.0f,
                0.8f + java.util.concurrent.ThreadLocalRandom.current().nextFloat() * 0.4f);
    }

    static ItemStack potion(Kind kind, ShatteredCrownConfig.WitchSupport settings) {
        ItemStack item = new ItemStack(Material.SPLASH_POTION);
        item.editMeta(org.bukkit.inventory.meta.PotionMeta.class, meta -> {
            switch (kind) {
                case FIRE_RESISTANCE -> {
                    meta.setColor(PotionEffectType.FIRE_RESISTANCE.getColor());
                    meta.addCustomEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE,
                            ticks(settings.fireResistanceSeconds()), 0), true);
                }
                case HEALING -> {
                    meta.setColor(PotionEffectType.INSTANT_HEALTH.getColor());
                    meta.addCustomEffect(new PotionEffect(PotionEffectType.INSTANT_HEALTH, 1, 0), true);
                }
                case REGENERATION -> {
                    meta.setColor(PotionEffectType.REGENERATION.getColor());
                    meta.addCustomEffect(new PotionEffect(PotionEffectType.REGENERATION,
                            ticks(settings.regenerationSeconds()), 0), true);
                }
            }
        });
        return item;
    }

    static boolean isSupport(Entity potion) {
        return potion.getPersistentDataContainer().has(SUPPORT);
    }

    /** Healing splash damages entities whose healing and harm are inverted; never let it land on them. */
    static boolean harmedBy(Entity potion, Entity entity) {
        return potion instanceof org.bukkit.entity.ThrownPotion thrown
                && thrown.getEffects().stream().anyMatch(effect -> effect.getType() == PotionEffectType.INSTANT_HEALTH)
                && Tag.ENTITY_TYPES_INVERTED_HEALING_AND_HARM.isTagged(entity.getType());
    }

    private static boolean burning(Mob ally) {
        return ally.getFireTicks() > 0 && !FIRE_IMMUNE.contains(ally.getType())
                && !ally.hasPotionEffect(PotionEffectType.FIRE_RESISTANCE);
    }

    private static double maxHealth(Mob ally) {
        var attribute = ally.getAttribute(Attribute.MAX_HEALTH);
        return attribute == null ? ally.getHealth() : attribute.getValue();
    }

    private static int ticks(double seconds) {
        return (int) Math.round(seconds * 20);
    }
}
