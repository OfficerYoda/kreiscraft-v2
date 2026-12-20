package de.kreiscraft.modules.wither;

import de.kreiscraft.core.event.PriorityListener;
import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.modules.shatteredcrown.EncounterService;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wither;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

public final class WitherListener implements PriorityListener {

    private static final String TEAM_NAME = "bedrock_wither";
    private static final String HALF_TAG = "Half";
    private static final NamespacedKey CROWN_ARTIFACT = new NamespacedKey("kreiscraft", "crown_artifact");
    // Preserve the nine-second delay: the original ten one-second callbacks started at t=0.
    private static final int DEATH_COUNTDOWN_TICKS = 9 * 20;
    private static final Particle.DustOptions[] DEATH_MARKER_DUST = {
            new Particle.DustOptions(Color.RED, 2.0f),
            new Particle.DustOptions(Color.ORANGE, 2.0f),
            new Particle.DustOptions(Color.BLACK, 2.0f)
    };

    private final Supplier<WitherConfig> config;
    private final MessageService messages;
    private final Scheduler scheduler;
    private final Supplier<EncounterService> encounters;

    /** Tracks in-flight death-countdown tasks so shutdown() can cancel them. */
    private final Set<Scheduler.Task> activeTasks = new LinkedHashSet<>();
    private final Set<UUID> ownedDeaths = new LinkedHashSet<>();
    private final Set<Runnable> ownedCleanup = new LinkedHashSet<>();

    public WitherListener(
            Supplier<WitherConfig> config, MessageService messages, Scheduler scheduler) {
        this(config, messages, scheduler, () -> null);
    }

    public WitherListener(Supplier<WitherConfig> config, MessageService messages, Scheduler scheduler,
            Supplier<EncounterService> encounters) {
        this.config = config;
        this.messages = messages;
        this.scheduler = scheduler;
        this.encounters = encounters;
    }

    private EncounterService owner(Entity entity) {
        EncounterService encounter = encounters.get();
        return encounter != null && encounter.ownsCombatant(entity) ? encounter : null;
    }

    private boolean crownArtifact(Entity entity) {
        return entity.getPersistentDataContainer().has(CROWN_ARTIFACT);
    }

    /** Cancels all in-flight death-countdown tasks. Call from {@code WitherModule.disable()}. */
    public void shutdown() {
        Set.copyOf(ownedCleanup).forEach(Runnable::run);
        ownedCleanup.clear();
        ownedDeaths.clear();
        activeTasks.forEach(Scheduler.Task::cancel);
        activeTasks.clear();
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof Wither wither)) {
            return;
        }
        EncounterService encounter = owner(wither);
        if (crownArtifact(wither) && encounter == null) {
            return; // Removed/persisted old roots must never become ordinary Wither gameplay.
        }
        WitherConfig cfg = config.get();
        // Encounter roots keep native health while ordinary Withers retain configurable enhancements.
        if (encounter == null) {
            AttributeInstance maxHealthAttr = wither.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealthAttr != null) {
                maxHealthAttr.setBaseValue(cfg.maxHealth());
                wither.setHealth(cfg.maxHealth());
            }
        }
        AttributeInstance attackAttr = wither.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attackAttr != null) {
            attackAttr.setBaseValue(cfg.attackDamage());
        }
        AttributeInstance armorAttr = wither.getAttribute(Attribute.ARMOR);
        if (armorAttr != null) {
            armorAttr.setBaseValue(cfg.armor());
        }
        addToWitherTeam(wither.getServer(), wither);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onExplosionPrime(ExplosionPrimeEvent event) {
        if (!(event.getEntity() instanceof Wither wither)) {
            return;
        }
        EncounterService encounter = owner(wither);
        if (crownArtifact(wither) && (encounter == null || wither.isDead() || !wither.isValid())) {
            event.setCancelled(true);
            return;
        }
        WitherConfig cfg = config.get();
        // Paper emits ExplosionPrimeEvent once for the vanilla post-charge spawn blast. Cancel it
        // so the configured power/fire/block-damage settings can replace it exactly once.
        // World#createExplosion does not emit another ExplosionPrimeEvent, so this cannot recurse
        // or produce a second immediate blast.
        event.setCancelled(true);
        if (encounter != null) {
            wither.getWorld().createExplosion(wither.getLocation(), (float) cfg.spawnExplosionPower(),
                    cfg.spawnExplosionFire(), cfg.spawnExplosionBlockDamage(), wither);
            return;
        }
        wither.getWorld()
                .createExplosion(
                        wither.getX(),
                        wither.getY(),
                        wither.getZ(),
                        (float) cfg.spawnExplosionPower(),
                        cfg.spawnExplosionFire(),
                        cfg.spawnExplosionBlockDamage());
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Wither wither)) {
            return;
        }
        if (crownArtifact(wither)) {
            return;
        }
        WitherConfig cfg = config.get();
        if (wither.getHealth() <= cfg.halfHealthThreshold()
                && !wither.getScoreboardTags().contains(HALF_TAG)) {
            wither.addScoreboardTag(HALF_TAG);
            Location halfLoc = wither.getLocation();
            World world = wither.getWorld();
            world.createExplosion(
                    halfLoc.getX(),
                    halfLoc.getY(),
                    halfLoc.getZ(),
                    (float) cfg.halfHealthExplosionPower(),
                    cfg.halfHealthExplosionFire(),
                    cfg.halfHealthExplosionBlockDamage());
            Team team = getOrCreateWitherTeam(wither.getServer());
            for (int i = 0; i < cfg.minionCount(); i++) {
                Entity skeleton = world.spawnEntity(halfLoc, EntityType.WITHER_SKELETON);
                team.addEntity(skeleton);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnedDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Wither wither)) {
            return;
        }
        EncounterService encounter = owner(wither);
        if (encounter == null || wither.isDead() || !wither.isValid()) {
            return;
        }
        WitherConfig cfg = config.get();
        // Preserve the configured fraction when the encounter uses a smaller, native health pool.
        double threshold = cfg.halfHealthThreshold()
                * (wither.getAttribute(Attribute.MAX_HEALTH).getValue() / cfg.maxHealth());
        if (wither.getHealth() - event.getFinalDamage() > threshold
                || wither.getScoreboardTags().contains(HALF_TAG)) {
            return;
        }
        wither.addScoreboardTag(HALF_TAG);
        Location loc = wither.getLocation();
        Team team = getOrCreateWitherTeam(wither.getServer());
        // Membership precedes the blast and any reentrant parent death; all children gate the same Anchor.
        for (int index = 0; index < cfg.minionCount(); index++) {
            encounter.spawnCombatant(loc, EntityType.WITHER_SKELETON, wither, team::addEntity);
        }
        wither.getWorld().createExplosion(loc, (float) cfg.halfHealthExplosionPower(),
                cfg.halfHealthExplosionFire(), cfg.halfHealthExplosionBlockDamage(), wither);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Wither wither)) {
            return;
        }
        if (crownArtifact(wither)) {
            event.getDrops().removeIf(item -> item.getType() == Material.NETHER_STAR);
            return;
        }
        Location loc = wither.getLocation();
        World world = loc.getWorld();
        List<ItemStack> drops = event.getDrops();
        if (!drops.isEmpty()) {
            for (ItemStack itemStack : drops) {
                Entity item = world.dropItem(loc, itemStack);
                item.setInvulnerable(true);
                item.setGlowing(true);
            }
            drops.clear();
        }

        Map<Player, BossBar> bars = showDeathBars(loc);

        int[] tick = {0};
        Scheduler.Task[] taskRef = {null};
        taskRef[0] = scheduler.runRepeating(Duration.ZERO, Duration.ofMillis(50), () -> {
            int currentTick = tick[0];
            // ponytail: reuse the countdown to mark only the origin, not the blast radius.
            if (currentTick % 4 == 0) {
                for (Particle.DustOptions dust : DEATH_MARKER_DUST) {
                    world.spawnParticle(Particle.DUST, loc, 20, 0.6, 0.6, 0.6, 0.0, dust);
                }
            }
            updateDeathBars(bars, currentTick);
            tick[0] = currentTick + 1;
            if (currentTick >= DEATH_COUNTDOWN_TICKS) {
                WitherConfig cfg = config.get();
                world.createExplosion(
                        loc.getX(),
                        loc.getY(),
                        loc.getZ(),
                        (float) cfg.deathExplosionPower(),
                        cfg.deathExplosionFire(),
                        cfg.deathExplosionBlockDamage());
                bars.forEach(Player::hideBossBar);
                if (taskRef[0] != null) {
                    taskRef[0].cancel();
                    activeTasks.remove(taskRef[0]);
                }
            }
        });
        activeTasks.add(taskRef[0]);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnedDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Wither wither)) {
            return;
        }
        EncounterService encounter = owner(wither);
        if (encounter == null) {
            if (crownArtifact(wither)) {
                event.getDrops().removeIf(item -> item.getType() == Material.NETHER_STAR);
            }
            return;
        }
        event.getDrops().removeIf(item -> item.getType() == Material.NETHER_STAR);
        UUID witherId = wither.getUniqueId();
        if (!ownedDeaths.add(witherId)) {
            return;
        }
        encounter.onCleanup(() -> ownedDeaths.remove(witherId));
        Location loc = wither.getLocation();
        World world = loc.getWorld();
        Map<Player, BossBar> bars = showDeathBars(loc);
        Runnable hide = encounter.onCleanup(() -> bars.forEach(Player::hideBossBar));
        int[] tick = {0};
        Scheduler.Task[] task = {null};
        task[0] = encounter.runRepeating(Duration.ZERO, Duration.ofMillis(50), () -> {
            int currentTick = tick[0];
            updateDeathBars(bars, currentTick);
            tick[0] = currentTick + 1;
            if (currentTick >= DEATH_COUNTDOWN_TICKS) {
                WitherConfig cfg = config.get();
                world.createExplosion(loc, (float) cfg.deathExplosionPower(), cfg.deathExplosionFire(),
                        cfg.deathExplosionBlockDamage(), wither);
                hide.run();
                task[0].cancel();
                activeTasks.remove(task[0]);
            }
        });
        activeTasks.add(task[0]);
        Runnable cleanup = encounter.onCleanup(() -> {
            hide.run();
            task[0].cancel();
            activeTasks.remove(task[0]);
        });
        ownedCleanup.add(cleanup);
        encounter.onCleanup(() -> ownedCleanup.remove(cleanup));
    }

    private Map<Player, BossBar> showDeathBars(Location location) {
        List<Player> players = location.getWorld().getPlayers();
        if (players.isEmpty()) {
            return Map.of();
        }
        int radius = config.get().deathBossBarRadius();
        double radiusSquared = (double) radius * radius;
        Map<Player, BossBar> bars = null;
        for (Player player : players) {
            if (player.getLocation().distanceSquared(location) <= radiusSquared) {
                BossBar bar = BossBar.bossBar(messages.renderFor(player, "wither.explosion-title"), 0,
                        BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
                if (bars == null) {
                    bars = new HashMap<>();
                }
                bars.put(player, bar);
                player.showBossBar(bar);
            }
        }
        return bars == null ? Map.of() : bars;
    }

    private void updateDeathBars(Map<Player, BossBar> bars, int tick) {
        if (bars.isEmpty()) {
            return;
        }
        float progress = Math.min(tick / (float) DEATH_COUNTDOWN_TICKS, 1.0f);
        for (BossBar bar : bars.values()) {
            if (bar.progress() != progress) {
                bar.progress(progress);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOwnedDrop(EntityDropItemEvent event) {
        if (event.getEntity() instanceof Wither wither && crownArtifact(wither)) {
            Item drop = event.getItemDrop();
            if (drop.getItemStack().getType() == Material.NETHER_STAR) {
                event.setCancelled(true);
                drop.remove();
            }
        }
    }

    private Team getOrCreateWitherTeam(Server server) {
        Scoreboard scoreboard = server.getScoreboardManager().getMainScoreboard();
        Team team = scoreboard.getTeam(TEAM_NAME);
        if (team == null) {
            team = scoreboard.registerNewTeam(TEAM_NAME);
            team.setAllowFriendlyFire(false);
        }
        return team;
    }

    private void addToWitherTeam(Server server, Entity entity) {
        getOrCreateWitherTeam(server).addEntity(entity);
    }
}
