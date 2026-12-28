package de.kreiscraft.modules.shatteredcrown;

import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.core.message.MessageService;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.TextDisplay;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Mob;
import org.bukkit.entity.EntityType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;

/**
 * Owns one managed battle's attempt, objectives and cancellable work on the server thread.
 * Communication policy: automatic cues stay in-world (displays, sounds, visuals, native boss bars),
 * never chat, action bars or replacement titles. Only debug replies and native death messages use chat.
 */
public final class EncounterController implements Listener, AutoCloseable, EncounterService {
    private static final NamespacedKey PROTECTED_SHOT = new NamespacedKey("kreiscraft", "crown_protected_shot");
    private static final NamespacedKey ORIGINAL_HEALTH = new NamespacedKey("kreiscraft", "crown_original_health");
    private static final int MAX_MOB_POPULATION = 20;
    private static final int LAST_DEFENDERS_GLOW = 10;
    /** Every defender is re-targeted once per this many ticks (about one second); the work is spread evenly. */
    private static final int TARGET_CYCLE_TICKS = 20;
    /** A defender keeps its target unless another player is closer by more than this many blocks. */
    private static final double TARGET_HYSTERESIS = 3;
    /** Highest footing below this scan height becomes the Bombardment ceiling. */
    private static final int BOMBARDMENT_CEILING = 20;
    private static final List<EntityType> SECOND_ROSTER_TYPES = List.of(EntityType.RAVAGER, EntityType.GUARDIAN,
            EntityType.PIGLIN_BRUTE, EntityType.VINDICATOR, EntityType.BLAZE, EntityType.BREEZE, EntityType.EVOKER,
            EntityType.WITCH, EntityType.SILVERFISH);
    private static final List<EntityType> OPENING_SINGLES = List.of(EntityType.HUSK, EntityType.ZOMBIE,
            EntityType.DROWNED, EntityType.SKELETON, EntityType.STRAY, EntityType.BOGGED, EntityType.PARCHED,
            EntityType.WITHER_SKELETON);
    private final Server server;
    private final DragonBattleAccess battles;
    private ShatteredCrownConfig nextConfig;
    private NamespacedKey nextWorldKey;
    private ShatteredCrownConfig config;
    private final Scheduler scheduler;
    private final MessageService messages;
    private final boolean externalRecovery;
    private AttackDamage attackDamage;

    private record AttackDamage(Player player, EnderDragon source, AttackFamily attack) {
    }

    private final Set<Mob> defenders = new java.util.LinkedHashSet<>();
    private List<Location> batchOccupied;
    private final java.util.Map<UUID, Anchor> combatOwners = new java.util.HashMap<>();
    private final Set<UUID> groundedArrows = new HashSet<>();
    /** Encounter tick until which each Witch's support throw also stands in for her own attack. */
    private final java.util.Map<UUID, Long> witchSupportUntil = new java.util.HashMap<>();
    private final java.util.Map<UUID, org.bukkit.event.entity.EntityRemoveEvent.Cause> removalCauses =
            new java.util.HashMap<>();
    private final java.util.Map<UUID, java.util.function.Consumer<Mob>> defenderInitializers =
            new java.util.HashMap<>();
    private final Set<UUID> unavailableWorlds = new HashSet<>();
    private Scheduler.Task discovery;
    private Scheduler.Task absence;
    private EnderDragon dragon;
    private final List<Anchor> anchors = new ArrayList<>();
    private UUID completed;
    private EncounterArena arena;
    private double originalMaxHealth;
    private double attemptMaxHealth;
    private int retryDelay;
    private EncounterWork work;
    private EncounterWork clockWork;
    private EncounterWork attackWork;
    private EncounterWork mainWork;
    private DebugAttack mainAttack;
    private final Set<EncounterWork> hazards = new HashSet<>();
    private boolean closed;
    private Scheduler.Task bombardmentCadence;
    private int targetCursor;
    private final List<BreathLane> lanes = new ArrayList<>();
    private final List<HuntArea> areas = new ArrayList<>();
    private final Set<HuntArea> pools = new HashSet<>();
    private final java.util.Map<UUID, Long> poolCooldowns = new java.util.HashMap<>();
    private long encounterTicks;
    private final java.util.Map<UUID, TextDisplay> marks = new java.util.HashMap<>();
    private boolean hunting;
    private boolean finalEntered;
    private int waveNumber;
    private int clearedWaves;
    private int wavePopulation;
    private int rosterUnits;
    private int finalWithers;
    private int openingArmorIndex;
    private boolean refillQueued;
    private final List<Mob> unassigned = new ArrayList<>();
    /** Defenders still waiting for their turn in the current targeting cycle. */
    private final ArrayDeque<Mob> cycleQueue = new ArrayDeque<>();
    private int sliceSize;
    private boolean installingWave;
    private EncounterWork waveWork;

    public enum AttackFamily {
        BOMBARDMENT, PREY, DIVE, SMASH
    }

    /** Permanent unlocks, independent of the current wave's temporary shield. */
    public Set<AttackFamily> unlockedAttacks() {
        if (dragon == null) {
            return Set.of();
        }
        var unlocked = java.util.EnumSet.of(AttackFamily.PREY);
        if (clearedWaves >= 1) {
            unlocked.add(AttackFamily.DIVE);
        }
        if (clearedWaves >= 2) {
            unlocked.add(AttackFamily.BOMBARDMENT);
        }
        if (clearedWaves >= 3) {
            unlocked.add(AttackFamily.SMASH);
        }
        return Set.copyOf(unlocked);
    }

    public int waveNumber() {
        return waveNumber;
    }

    public int wavePopulation() {
        return wavePopulation;
    }

    public int rosterUnits() {
        return rosterUnits;
    }

    private double nextGateFraction() {
        return waveNumber < 2 ? 0.65 : 0.30;
    }

    private boolean shielded() {
        return installingWave || !anchors.isEmpty();
    }

    private Scheduler.Task finalAcceptance;
    private final List<Location> openingGround = new ArrayList<>();
    private double[] explosionBuckets;
    private int explosionCursor;
    private final java.util.Map<EntityDamageEvent, Double> explosionReservations = new java.util.IdentityHashMap<>();
    private final java.util.Map<EntityDamageEvent, Double> damageReservations = new java.util.IdentityHashMap<>();
    private boolean landingRequested;
    private boolean landingDue;
    private Scheduler.Task landingDeferral;
    private boolean landingWindow;
    private Scheduler.Task landingMonitor;
    private Scheduler.Task landingDeadline;
    private Scheduler.Task landingEnd;
    private DragonFlight flight;
    private boolean flightDamage;
    private boolean manualMode;
    private DebugAttack debugAttack;
    private Player debugTarget;
    private HuntRotation rotation;
    private final java.util.random.RandomGenerator random;
    private Scheduler.Task rotationLoop;
    private long nextLanding;
    private boolean landingNeedsRangedTurn;
    private UUID populationWorld;
    private int entryPopulation;
    private Integer playersOverride;
    private long graceTicks;
    private Scheduler.Task entryDiscovery;

    private boolean openingGrace() {
        return graceTicks > 0 && debugAttack == null;
    }

    private void discoverSoon() {
        if (!closed && dragon == null && entryDiscovery == null) {
            entryDiscovery = scheduler.runLater(Duration.ZERO, () -> {
                entryDiscovery = null;
                pulse();
            });
        }
    }

    /** Frozen server-wide population at first entry; occupied-End recovery snapshots discovery. */
    public int firstEntryPopulation() {
        return entryPopulation;
    }

    /** Remaining preparation time; manual attack debugging does not replenish this clock. */
    public double remainingGraceSeconds() {
        return graceTicks / 20.0;
    }

    /** Everyone connected in the managed End, regardless of mode, health or arena position. */
    public int scalingPopulation() {
        if (closed) {
            return 0;
        }
        World world = dragon == null ? server.getWorld(nextWorldKey) : dragon.getWorld();
        if (world == null || unavailableWorlds.contains(world.getUID())) {
            return 0;
        }
        // Paper's world entity roster omits connected dead players awaiting respawn.
        int count = 0;
        for (Player player : server.getOnlinePlayers()) {
            if (player.getWorld().equals(world)) {
                count++;
            }
        }
        return count;
    }

    /** Debug-only simulated player count for wave rosters in the current attempt; {@code null} uses real counts. */
    public Integer playersOverride() {
        return playersOverride;
    }

    private int rosterPopulation(int real) {
        return playersOverride != null ? playersOverride : real;
    }

    public int combatPopulation() {
        return arena == null ? 0 : (int) dragon.getWorld().getPlayers().stream().filter(arena::participant).count();
    }

    private boolean isManagedWorld(World world) {
        return world != null && world.getEnvironment() == World.Environment.THE_END
                && nextWorldKey.equals(world.getKey());
    }

    private boolean hasCandidateDragon(World world) {
        if (!isManagedWorld(world) || unavailableWorlds.contains(world.getUID())) {
            return false;
        }
        var battle = battles.battle(world);
        return battle != null && battle.getEnderDragon() != null
                && !battle.getEnderDragon().getUniqueId().equals(completed);
    }

    private void recordEntry(World world) {
        if (!closed && dragon == null && entryPopulation == 0 && isManagedWorld(world)
                && !unavailableWorlds.contains(world.getUID())) {
            populationWorld = world.getUID();
            entryPopulation = server.getOnlinePlayers().size();
        }
    }

    enum DebugAttack {
        DIVE, SMASH, PREY, BOMBARDMENT, LANDING
    }

    private boolean attacking() {
        return hunting || debugAttack != null || config.movementAttacks() && !manualMode && !openingGrace();
    }

    private List<Player> attackTargets() {
        if (debugTarget != null) {
            return isParticipant(debugTarget) ? List.of(debugTarget) : List.of();
        }
        return attackParticipants();
    }

    private List<Player> attackParticipants() {
        return dragon.getWorld().getPlayers().stream().filter(arena::participant)
                .sorted(java.util.Comparator.comparing(Player::getUniqueId)).toList();
    }

    private boolean busy() {
        return mainWork != null;
    }

    private boolean pendingArea() {
        return areas.stream().anyMatch(area -> !pools.contains(area));
    }

    void debugStatus(CommandSender sender) {
        if (dragon == null) {
            messages.send(sender, "shattered-crown.debug-no-encounter");
            messages.send(sender, "shattered-crown.debug-status", "status",
                    "combat-population=0, scaling-population=" + scalingPopulation()
                            + ", entry-snapshot=" + entryPopulation + ", grace-seconds=0.0");
            return;
        }
        messages.send(sender, "shattered-crown.debug-status", "status",
                "mode=" + (manualMode ? "manual" : "automatic") + ", phase="
                        + (hunting ? "hunt" : "anchors") + ", final=" + finalEntered
                        + ", main=" + (busy() ? "executing" : "idle")
                        + ", attack=" + activeAttack() + ", hazards=" + hazards.size()
                        + ", queued=[" + (rotation == null ? "" : rotation.queued()) + "]"
                        + ", last-selection=" + (rotation == null ? "none" : rotation.selected())
                        + ", next-warning-seconds="
                        + (rotation == null ? (manualMode ? "paused" : openingGrace() ? "grace" : "idle")
                                : rotation.remainingTicks(encounterTicks) / 20.0)
                        + ", available=" + availableAttacks()
                        + ", lanes=" + lanes.size() + ", marks=" + marks.size() + ", areas=" + areas.size()
                        + ", landing=" + landingRequested + ", flight=" + (flight != null)
                        + ", landing-window=" + landingWindow
                        + ", native=" + dragon.getPhase()
                        + ", combat-population=" + combatPopulation() + ", scaling-population=" + scalingPopulation()
                        + ", entry-snapshot=" + entryPopulation + ", grace-seconds=" + remainingGraceSeconds()
                        + ", wave=" + waveNumber + ", shield=" + shielded() + ", objectives=" + (4 - anchors.size())
                        + "/4"
                        + ", defenders=" + defenders.size() + ", wave-population=" + wavePopulation
                        + ", mob-population=" + Math.min(wavePopulation, MAX_MOB_POPULATION)
                        + ", roster-units=" + rosterUnits
                        + ", players-override=" + (playersOverride == null ? "none" : playersOverride)
                        + ", unlocked=" + unlockedAttacks());
    }

    void debugWave(int selected, CommandSender sender) {
        debugWave(selected, null, sender);
    }

    void debugWave(int selected, Integer population, CommandSender sender) {
        if (population != null && population < 0) {
            throw new IllegalArgumentException("Population must not be negative");
        }
        if (closed) {
            messages.send(sender, "shattered-crown.debug-disabled");
            return;
        }
        if (dragon == null) {
            pulse();
        }
        if (dragon == null) {
            messages.send(sender, "shattered-crown.debug-no-encounter");
            return;
        }
        if (selected < 1 || selected > 3) {
            throw new IllegalArgumentException("Wave must be 1, 2 or 3");
        }
        debugPause();
        if (!replaceWaveWork()) {
            return;
        }
        clearedWaves = selected - 1;
        entryPopulation = server.getOnlinePlayers().size();
        dragon.setHealth(attemptMaxHealth * (selected == 1 ? 1 : selected == 2 ? 0.65 : 0.30));
        enterWave(selected, population != null ? population
                : rosterPopulation(selected == 1 ? entryPopulation : scalingPopulation()));
        if (dragon != null) {
            messages.send(sender, "shattered-crown.debug-wave", "wave", selected);
            debugStatus(sender);
        }
    }

    /** Discards owned wave/extension work and pending gate acceptance; false if the attempt ended meanwhile. */
    private boolean replaceWaveWork() {
        if (finalAcceptance != null) {
            finalAcceptance.cancel();
            finalAcceptance = null;
        }
        damageReservations.keySet().forEach(event -> event.setCancelled(true));
        damageReservations.clear();
        explosionReservations.clear();
        poolCooldowns.clear();
        java.util.Arrays.fill(explosionBuckets, 0);
        EnderDragon source = dragon;
        EncounterWork replaced = work;
        work.close(); // Includes generic extension-owned entities/tasks, not just current attacks/Anchors.
        if (closed || dragon != source || work != replaced) {
            return false;
        }
        work = new EncounterWork(scheduler, server.getLogger());
        waveWork = null;
        combatOwners.clear();
        defenderInitializers.clear();
        return true;
    }

    /**
     * Sizes this attempt's wave rosters as if exactly {@code population} players were present, or restores real
     * counts for {@code null}. A shielded wave is rebuilt at once; manual/automatic mode, health and unlocks stay.
     */
    void debugPlayers(Integer population, CommandSender sender) {
        if (population != null && population < 0) {
            throw new IllegalArgumentException("Population must not be negative");
        }
        if (closed) {
            messages.send(sender, "shattered-crown.debug-disabled");
            return;
        }
        if (dragon == null) {
            pulse();
        }
        if (dragon == null) {
            messages.send(sender, "shattered-crown.debug-no-encounter");
            return;
        }
        playersOverride = population;
        if (shielded() && !installingWave) {
            resetAttacks();
            if (!replaceWaveWork()) {
                return;
            }
            enterWave(waveNumber, rosterPopulation(waveNumber == 1 ? entryPopulation : scalingPopulation()));
        }
        if (dragon != null) {
            if (population == null) {
                messages.send(sender, "shattered-crown.debug-players-reset");
            } else {
                messages.send(sender, "shattered-crown.debug-players", "players", population);
            }
            debugStatus(sender);
        }
    }

    private String activeAttack() {
        return busy() ? mainAttack.name() : "none";
    }

    void debugPause() {
        manualMode = true;
        resetAttacks();
    }

    void debugCancel() {
        debugPause();
    }

    void debugResume() {
        resetAttacks();
        manualMode = false;
        if (dragon == null) {
            return;
        }
        if (hunting) {
            hunting = false;
            startHunt();
        } else {
            scheduleBombardments();
        }
    }

    void debugTrigger(DebugAttack attack, Player target, CommandSender sender) {
        if (closed) {
            messages.send(sender, "shattered-crown.debug-disabled");
            return;
        }
        if (dragon == null) {
            pulse();
        }
        if (dragon == null) {
            messages.send(sender, "shattered-crown.debug-no-encounter");
            return;
        }
        if (!(attack == DebugAttack.BOMBARDMENT && target == null) && !isParticipant(target)) {
            messages.send(sender, "shattered-crown.debug-target-ineligible");
            return;
        }
        debugPause();
        debugAttack = attack;
        debugTarget = target;
        arena.resetRejection();
        try {
            switch (attack) {
                case DIVE -> warnLane();
                case SMASH -> smash();
                case PREY -> markPrey();
                case BOMBARDMENT -> warnBombardment();
                case LANDING -> requestLanding();
            }
        } catch (RuntimeException error) {
            resetAttacks();
            server.getLogger().log(java.util.logging.Level.WARNING, "[Shattered Crown] Debug attack failed", error);
            messages.send(sender, "shattered-crown.debug-failed", "reason", error.getMessage());
            return;
        }
        if (!busy()) {
            Component reason = arena.rejection(messages, sender);
            resetAttacks();
            messages.send(sender, "shattered-crown.debug-not-started", "reason", reason);
            return;
        }
        if (target == null) {
            messages.send(sender, "shattered-crown.debug-started-all", "attack", attack);
        } else {
            messages.send(sender, "shattered-crown.debug-started", "attack", attack, "player", target.getName());
        }
    }

    private void resetAttacks() {
        resetAttacks(true);
    }

    private void resetAttacks(boolean discardRound) {
        if (rotationLoop != null) {
            rotationLoop.cancel();
            rotationLoop = null;
        }
        if (attackWork != null) {
            attackWork.close();
            attackWork = new EncounterWork(scheduler, server.getLogger());
        }
        endLanding();
        stopBombardments();
        lanes.clear();
        marks.clear();
        areas.clear();
        pools.clear();
        poolCooldowns.clear();
        if (discardRound) {
            rotation = null;
            landingNeedsRangedTurn = false;
        }
        debugAttack = null;
        debugTarget = null;
    }

    private void scheduleBombardments() {
        if (config.movementAttacks()) {
            startRotation();
            return;
        }
        if (!manualMode && !openingGrace()) {
            Duration cadence = seconds(config.bombardmentCadenceSeconds());
            bombardmentCadence = attackWork.repeating(cadence, cadence, () -> {
                if (unlockedAttacks().contains(AttackFamily.BOMBARDMENT)) {
                    warnBombardment();
                }
            });
        }
    }

    /** A queued spawn; {@code size} is how many living mobs it adds, so it never straddles the cap. */
    private record PendingSpawn(int size, Runnable spawn) {
    }

    private static final class Anchor {
        private EnderCrystal crystal;
        private final UUID id;
        private final Location home;
        private final List<Mob> wave = new ArrayList<>();
        private boolean waveInstalled;
        private final java.util.ArrayDeque<PendingSpawn> pending = new java.util.ArrayDeque<>();
        private int recoveryPasses;
        private int spawnCount;
        private int spawnIndex;

        private Anchor(EnderCrystal crystal, Location home) {
            this.crystal = crystal;
            this.id = crystal.getUniqueId();
            this.home = home;
        }
    }

    public EncounterController(Server server, DragonBattleAccess battles,
            ShatteredCrownConfig config, Scheduler scheduler, MessageService messages) {
        this(server, battles, config, scheduler, messages, java.util.random.RandomGenerator.getDefault());
    }

    /** Seedable randomness at the Encounter boundary for reproducible scheduling checks. */
    public EncounterController(Server server, DragonBattleAccess battles,
            ShatteredCrownConfig config, Scheduler scheduler, MessageService messages,
            java.util.random.RandomGenerator random) {
        this(server, battles, config, scheduler, messages, random, false);
    }

    EncounterController(Server server, DragonBattleAccess battles,
            ShatteredCrownConfig config, Scheduler scheduler, MessageService messages,
            java.util.random.RandomGenerator random, boolean externalRecovery) {
        this.random = java.util.Objects.requireNonNull(random);
        this.server = server;
        this.battles = battles;
        this.config = config;
        this.nextConfig = config;
        this.nextWorldKey = NamespacedKey.fromString(config.worldKey());
        this.scheduler = scheduler;
        this.messages = messages;
        this.externalRecovery = externalRecovery;
    }

    public void start() {
        if (closed) {
            return;
        }
        if (!externalRecovery) {
            server.getWorlds().forEach(world -> world.getEntities().forEach(this::recoverStale));
        }
        World occupied = server.getWorld(nextWorldKey);
        if (occupied != null && scalingPopulation() > 0) {
            recordEntry(occupied);
        }
        if (discovery == null) {
            discovery = scheduler.runRepeating(Duration.ZERO, Duration.ofSeconds(1), this::pulse);
        }
    }

    /** Validated Server Configuration takes effect only when a fresh attempt starts. */
    public void configure(ShatteredCrownConfig next) {
        if (dragon == null && !next.worldKey().equals(nextConfig.worldKey())) {
            populationWorld = null;
            entryPopulation = 0;
        }
        nextConfig = next;
        nextWorldKey = NamespacedKey.fromString(next.worldKey());
        retryDelay = 0;
    }

    private void pulse() {
        if (closed) {
            return;
        }
        if (retryDelay > 0) {
            retryDelay--;
            return;
        }
        try {
            discover();
        } catch (RuntimeException exception) {
            abort(exception);
        }
    }

    private void abort(RuntimeException exception) {
        cleanup(true);
        retryDelay = 30;
        server.getLogger().log(java.util.logging.Level.WARNING,
                "[Shattered Crown] Encounter aborted; retry in 30 seconds", exception);
    }

    private void discover() {
        if (dragon != null) {
            if (!dragon.isValid()) {
                cleanup(false);
                return;
            }
            maintainDefenders();
            updateAbsence(null, false);
            return;
        }
        config = nextConfig;
        World world = server.getWorld(nextWorldKey);
        int population = world == null ? 0 : scalingPopulation();
        if (world == null || population == 0) {
            populationWorld = null;
            entryPopulation = 0;
        }
        if (world == null || unavailableWorlds.contains(world.getUID())
                || world.getEnvironment() != World.Environment.THE_END || population == 0) {
            return;
        }
        recordEntry(world);
        var battle = battles.battle(world);
        if (battle == null || battle.getEnderDragon() == null
                || battle.getEnderDragon().getUniqueId().equals(completed)) {
            return;
        }
        var candidate = battle.getEnderDragon();
        var candidateArena = new EncounterArena(candidate.getPodium(), config);
        if (candidate.isDead() || candidate.getHealth() <= 0
                || candidate.getPhase() == EnderDragon.Phase.DYING
                || world.getPlayers().stream().noneMatch(candidateArena::participant)) {
            return;
        }
        List<Location> grounds = candidateArena.openingGround();
        if (grounds.size() != 4) {
            retryDelay = 30;
            server.getLogger().warning("[Shattered Crown] No usable Anchor ground in " + world.getKey()
                    + "; check arena/Anchor geometry and terrain. Retrying in 30 seconds.");
            return;
        }
        dragon = candidate;
        work = new EncounterWork(scheduler, server.getLogger());
        clockWork = new EncounterWork(scheduler, server.getLogger());
        attackWork = new EncounterWork(scheduler, server.getLogger());
        // Extra tick prevents a hit between clock pulses expiring before a full rolling window.
        explosionBuckets = new double[(int) Math.ceil(config.explosionWindowSeconds() * 20) + 1];
        startExplosionClock();
        clockWork.repeating(Duration.ofMillis(50), Duration.ofMillis(50), this::targetSlice);
        clockWork.repeating(Duration.ofMillis(500), Duration.ofMillis(500), this::witchSupport);
        arena = candidateArena;
        originalMaxHealth = dragon.getAttribute(Attribute.MAX_HEALTH).getBaseValue();
        dragon.getPersistentDataContainer().set(ORIGINAL_HEALTH, PersistentDataType.DOUBLE, originalMaxHealth);
        dragon.getAttribute(Attribute.MAX_HEALTH).setBaseValue(config.maxHealth());
        attemptMaxHealth = dragon.getAttribute(Attribute.MAX_HEALTH).getValue();
        dragon.setHealth(attemptMaxHealth);
        openingGround.addAll(grounds);
        graceTicks = Math.round(config.openingGraceSeconds() * 20);
        enterWave(1, rosterPopulation(entryPopulation));
        if (dragon != candidate || closed) {
            return;
        }
        targetCursor = 0;
        if (graceTicks > 0) {
            startGraceClock();
        }
    }

    private void startGraceClock() {
        ownDragonPhase();
        dragon.setPhase(EnderDragon.Phase.CIRCLING);
        final Scheduler.Task[] clock = new Scheduler.Task[1];
        clock[0] = clockWork.repeating(Duration.ofMillis(50), Duration.ofMillis(50), () -> {
            if (--graceTicks == 0) {
                clock[0].cancel();
                if (!manualMode) {
                    if (config.movementAttacks()) {
                        startRotation();
                        return;
                    }
                    if (hunting) {
                        hunting = false;
                        startHunt();
                        warnLane();
                    } else {
                        warnBombardment();
                        scheduleBombardments();
                    }
                }
            }
        });
    }

    private static Duration seconds(double value) {
        return Duration.ofMillis(Math.round(value * 1000));
    }

    private void enterFinalGate() {
        if (waveNumber >= 3 || dragon == null || shielded()) {
            return;
        }
        enterWave(waveNumber + 1, rosterPopulation(scalingPopulation()));
    }

    private void enterWave(int selected, int population) {
        waveNumber = selected; // Install the shield before any public spawn callback can reenter damage.
        finalEntered = selected == 3;
        wavePopulation = population;
        population = Math.min(population, MAX_MOB_POPULATION);
        rosterUnits = selected == 3 ? finalWardens(population) : population;
        finalWithers = finalWithers(population);
        installingWave = true;
        EnderDragon source = dragon;
        hunting = false;
        resetAttacks(!config.movementAttacks());
        if (dragon != source || closed) {
            return;
        }
        try {
            if (waveWork != null) {
                waveWork.close();
            }
            defenders.clear();
            witchSupportUntil.clear();
            unassigned.clear();
            cycleQueue.clear();
            removalCauses.clear();
            anchors.clear();
            defenderInitializers.clear();
            waveWork = requireWork().child(() -> {
                groundedArrows.clear();
            });
            var openingRoster = selected == 1 ? openingRoster(population) : List.<List<OpeningGroup>>of();
            openingArmorIndex = 0;
            for (int index = 0; index < openingGround.size(); index++) {
                Location ground = arena.anchorSite(openingGround.get(index));
                openingGround.set(index, ground);
                installAnchor(ground, selected == 1 ? openingRoster.get(index) : List.of());
            }
            refill();
            for (Anchor anchor : anchors) {
                anchor.crystal.setGlowing(cleared(anchor));
            }
            installingWave = false;
        } catch (RuntimeException exception) {
            cleanup(true);
            retryDelay = 30;
            server.getLogger().log(java.util.logging.Level.WARNING,
                    "[Shattered Crown] Anchor wave setup aborted; retry in 30 seconds", exception);
            return;
        }
        scheduleBombardments();
        updateAbsence(null, false);
    }

    private void startHunt() {
        if (hunting) {
            return;
        }
        hunting = true;
        nextLanding = encounterTicks + Math.round(config.landingCadenceSeconds() * 20);
        if (manualMode || openingGrace()) {
            return;
        }
        if (config.movementAttacks()) {
            startRotation();
            return;
        }
        Duration cadence = seconds(attackCadence(config.laneCadenceSeconds(), config.laneWarningSeconds() + 0.5));
        Duration landingCadence = seconds(attackCadence(config.landingCadenceSeconds(), 10));
        attackWork.repeating(landingCadence, landingCadence, () -> {
            if (!landingRequested && !landingDue) {
                landingDue = true;
                double pressure = Math.max(config.laneWarningSeconds() + config.laneLifetimeSeconds(),
                        Math.max(config.preyCountdownSeconds() + poolLifetime(),
                                config.sweepWarningSeconds()));
                landingDeferral =
                        attackWork.later(seconds(pressure + config.landingApproachSeconds()), () -> landingDue = false);
                requestLanding();
            }
        });
        attackWork.repeating(Duration.ofMillis(250), Duration.ofMillis(250), () -> {
            if (landingDue && !landingRequested) {
                requestLanding();
            }
        });
        Duration preyCadence = seconds(attackCadence(config.preyCadenceSeconds(),
                config.preyCountdownSeconds() + 0.5));
        attackWork.repeating(preyCadence, preyCadence, this::markPrey);
        Duration sweepCadence =
                seconds(attackCadence(config.sweepCadenceSeconds(), config.sweepWarningSeconds() + 0.5));
        attackWork.repeating(sweepCadence, sweepCadence, this::warnSweep);
        attackWork.repeating(cadence, cadence, this::warnLane);
    }

    /** Runnable families retain their permanent wave unlocks during later shields. */
    public Set<AttackFamily> availableAttacks() {
        var available = java.util.EnumSet.noneOf(AttackFamily.class);
        available.addAll(unlockedAttacks());
        return Set.copyOf(available);
    }

    private void startRotation() {
        if (manualMode || openingGrace() || rotationLoop != null || dragon == null) {
            return;
        }
        if (rotation == null) {
            rotation = new HuntRotation(random);
            landingNeedsRangedTurn = true; // Even an overdue landing cannot replace the first grace-expiry warning.
        }
        rotationLoop = attackWork.repeating(Duration.ofMillis(50), Duration.ofMillis(50), this::rotationTick);
        rotationTick(); // The first warning starts at grace expiry, not one pulse later.
    }

    private void rotationTick() {
        if (manualMode || openingGrace() || busy() || dragon == null) {
            return;
        }
        if (hunting && encounterTicks >= nextLanding && !landingNeedsRangedTurn) {
            nextLanding = encounterTicks + Math.round(config.landingCadenceSeconds() * 20);
            requestLanding();
            if (busy()) {
                return;
            }
        }
        if (!rotation.ready(encounterTicks)) {
            return;
        }
        arena.resetRejection();
        landingNeedsRangedTurn = false;
        switch (rotation.next(availableAttacks())) {
            case BOMBARDMENT -> warnBombardment();
            case PREY -> markPrey();
            case DIVE -> warnLane();
            case SMASH -> smash();
        }
    }

    private double attackCadence(double ordinary, double minimum) {
        return finalEntered ? Math.max(minimum, ordinary * config.finalCadenceFactor()) : ordinary;
    }

    private double poolLifetime() {
        return config.poolLifetimeSeconds() * (finalEntered ? config.finalPoolLifetimeFactor() : 1);
    }

    private void startExplosionClock() {
        // One fixed-size tick ring, not one expiry task per hit: even fractional bed hits stay bounded.
        clockWork.repeating(Duration.ofMillis(50), Duration.ofMillis(50), () -> {
            encounterTicks++;
            poolCooldowns.values().removeIf(expiry -> expiry <= encounterTicks);
            explosionCursor = (explosionCursor + 1) % explosionBuckets.length;
            explosionBuckets[explosionCursor] = 0;
        });
    }

    private static boolean explosive(EntityDamageEvent event) {
        return event.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION;
    }

    private static void capDamage(EntityDamageEvent event, double maximum) {
        if (maximum <= 0) {
            event.setCancelled(true);
        } else if (event.getFinalDamage() > maximum) {
            event.setDamage(Math.max(0, event.getDamage() - (event.getFinalDamage() - maximum)));
            // Unexpected positive/nonlinear modifiers must never defeat the safety cap.
            if (event.getFinalDamage() > maximum) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDamageAccepted(EntityDamageEvent event) {
        if (dragon == null && damageReservations.isEmpty() && explosionReservations.isEmpty()) {
            return;
        }
        damageReservations.remove(event);
        Double reserved = explosionReservations.remove(event);
        if (reserved != null && !event.isCancelled() && explosionBuckets != null) {
            explosionBuckets[explosionCursor] += Math.min(reserved, event.getFinalDamage());
        }
        Entity target = event.getEntity() instanceof ComplexEntityPart part ? part.getParent() : event.getEntity();
        if (!event.isCancelled() && target.equals(dragon) && waveNumber < 3 && !shielded() && finalAcceptance == null
                && Double.isFinite(event.getFinalDamage()) && event.getFinalDamage() > 0
                && dragon.getHealth() - event.getFinalDamage() <= attemptMaxHealth * nextGateFraction()) {
            // MONITOR only observes acceptance. Native damage applies before this owned callback;
            // the HIGHEST health floor protects subsequent hits until the Anchors are installed.
            finalAcceptance = runLater(Duration.ZERO, () -> {
                finalAcceptance = null;
                if (dragon != null && dragon.isValid() && waveNumber < 3 && !shielded()
                        && dragon.getHealth() <= attemptMaxHealth * nextGateFraction()) {
                    enterFinalGate();
                }
            });
        }
    }

    private static boolean sitting(EnderDragon.Phase phase) {
        return phase == EnderDragon.Phase.SEARCH_FOR_BREATH_ATTACK_TARGET
                || phase == EnderDragon.Phase.ROAR_BEFORE_ATTACK || phase == EnderDragon.Phase.BREATH_ATTACK;
    }

    private void requestLanding() {
        startAction(DebugAttack.LANDING, this::requestLanding);
    }

    private void requestLanding(EncounterWork owner) {
        if (flight != null || !attacking() || dragon == null || debugAttack == null && !anchors.isEmpty()
                || landingRequested || !lanes.isEmpty()
                || !marks.isEmpty() || pendingArea()
                || dragon.getWorld().getPlayers().stream().noneMatch(arena::participant) || !arena.landingSafe()
                || dragon.getPhase() == EnderDragon.Phase.DYING) {
            return;
        }
        ownDragonPhase();
        owner.onCleanup(this::releaseLanding);
        landingDue = false;
        if (landingDeferral != null) {
            landingDeferral.cancel();
            landingDeferral = null;
        }
        landingRequested = true;
        dragon.setPhase(EnderDragon.Phase.FLY_TO_PORTAL);
        if (dragon == null || !attacking()) {
            return;
        }
        landingDeadline = owner.later(seconds(config.landingApproachSeconds()), this::endLanding);
        landingMonitor = owner.repeating(Duration.ofMillis(50), Duration.ofMillis(50), () -> {
            if (!arena.landingSafe() || dragon.getWorld().getPlayers().stream().noneMatch(arena::participant)) {
                endLanding();
            } else if (!landingWindow && sitting(dragon.getPhase()) && arena.atPodium(dragon.getLocation())) {
                beginLandingWindow(owner);
                dragon.setPhase(EnderDragon.Phase.SEARCH_FOR_BREATH_ATTACK_TARGET);
            }
        });
    }

    private void beginLandingWindow(EncounterWork owner) {
        if (landingWindow || owner == null || owner.isClosed()) {
            return;
        }
        landingWindow = true;
        if (landingDeadline != null) {
            landingDeadline.cancel();
        }
        landingEnd = owner.later(seconds(config.landingWindowSeconds()), this::endLanding);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDragonPhase(org.bukkit.event.entity.EnderDragonChangePhaseEvent event) {
        if (event.getEntity().equals(dragon) && openingGrace()
                && event.getNewPhase() != EnderDragon.Phase.CIRCLING) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity().equals(dragon) && flight != null && !flight.isClosed()
                && event.getNewPhase() != EnderDragon.Phase.CHARGE_PLAYER
                && event.getNewPhase() != EnderDragon.Phase.DYING) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity().equals(dragon) && event.getNewPhase() == EnderDragon.Phase.DYING
                && (clearedWaves < 3 || shielded())) {
            event.setCancelled(true);
            if (anchors.isEmpty()) {
                enterFinalGate();
            }
            return;
        }
        if (!event.getEntity().equals(dragon) || !landingRequested || event.getNewPhase() == EnderDragon.Phase.DYING) {
            return;
        }
        if (sitting(event.getNewPhase()) || landingWindow) {
            if (arena.atPodium(dragon.getLocation())) {
                beginLandingWindow(mainWork);
            }
            event.setNewPhase(EnderDragon.Phase.SEARCH_FOR_BREATH_ATTACK_TARGET);
        } else if (event.getNewPhase() != EnderDragon.Phase.FLY_TO_PORTAL
                && event.getNewPhase() != EnderDragon.Phase.LAND_ON_PORTAL) {
            event.setCancelled(true);
        }
    }

    private void endLanding() {
        if (mainAttack == DebugAttack.LANDING && mainWork != null) {
            mainWork.close();
        } else {
            releaseLanding();
        }
    }

    private void releaseLanding() {
        boolean wasSitting = dragon != null && sitting(dragon.getPhase());
        landingRequested = false;
        landingDue = false;
        if (landingDeferral != null) {
            landingDeferral.cancel();
            landingDeferral = null;
        }
        landingWindow = false;
        if (landingMonitor != null) {
            landingMonitor.cancel();
            landingMonitor = null;
        }
        if (landingDeadline != null) {
            landingDeadline.cancel();
            landingDeadline = null;
        }
        if (landingEnd != null) {
            landingEnd.cancel();
            landingEnd = null;
        }
        if (dragon != null && attacking() && dragon.getPhase() != EnderDragon.Phase.DYING) {
            dragon.setPhase(wasSitting ? EnderDragon.Phase.LEAVE_PORTAL : EnderDragon.Phase.CIRCLING);
        }
    }

    private void warnLane() {
        if (debugAttack == null && !unlockedAttacks().contains(AttackFamily.DIVE)) {
            return;
        }
        startAction(DebugAttack.DIVE, this::warnLane);
    }

    private void warnLane(EncounterWork owner) {
        if (flight != null) {
            return;
        }
        if (!attacking() || landingRequested || landingDue || dragon == null
                || lanes.size() >= 2
                || !marks.isEmpty() || pendingArea()
                || lanes.stream().anyMatch(lane -> !lane.active)) {
            return;
        }
        var targets = attackTargets();
        if (targets.isEmpty()) {
            return;
        }
        Player target = targets.get(Math.floorMod(targetCursor++, targets.size()));
        Location center = config.movementAttacks() ? arena.groundBelow(target.getLocation()) : target.getLocation();
        if (center == null) {
            return;
        }
        var candidate =
                new BreathLane(center, config.laneLength(), config.laneWidth(), targetCursor % 2 == 1);
        var participants = attackParticipants();
        boolean moving = config.movementAttacks() || debugAttack == DebugAttack.DIVE;
        if (moving && (!arena.surface(candidate) || !new DivePath(candidate).fits(arena))
                || !arena.laneSafe(candidate, lanes, participants)) {
            candidate =
                    new BreathLane(center, config.laneLength(), config.laneWidth(), !candidate.eastWest);
            if (moving && (!arena.surface(candidate) || !new DivePath(candidate).fits(arena))
                    || !arena.laneSafe(candidate, lanes, participants)) {
                return;
            }
        }
        final BreathLane lane = candidate;
        if (config.movementAttacks() || debugAttack == DebugAttack.DIVE) {
            dive(lane, target, owner);
            return;
        }
        EnderDragon source = dragon;
        lane.indicator = lane.center.getWorld().spawn(lane.center.clone().add(0, 1.5, 0), TextDisplay.class);
        if (owner.isClosed() || dragon != source || !hunting || !lane.indicator.isValid()) {
            lane.indicator.remove();
            return;
        }
        EncounterWork laneWork = attackWork.child(() -> lanes.remove(lane));
        hazards.add(laneWork);
        laneWork.onCleanup(() -> hazards.remove(laneWork));
        laneWork.onCleanup(owner::close);
        owner.onCleanup(() -> {
            if (!lane.active) {
                laneWork.close();
            }
        });
        laneWork.own(lane.indicator, "lane");
        battles.faceWarningToViewer(lane.indicator);
        if (owner.isClosed()) {
            return;
        }
        lanes.add(lane);
        targets.forEach(player -> {
            player.playSound(lane.center, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.4f);
        });
        // Keep the display valid for flight/scope watchdogs without showing warning or lifetime countdowns.
        lane.indicator.text(Component.empty());
        drawLane(lane);
        final Scheduler.Task[] refresh = new Scheduler.Task[1];
        refresh[0] = laneWork.repeating(Duration.ofMillis(250), Duration.ofMillis(250), () -> {
            lane.age += 0.25;
            if (!lane.indicator.isValid() || !lane.active && !isParticipant(target)) {
                lane.indicator.remove();
                lanes.remove(lane);
                refresh[0].cancel();
                laneWork.close();
                return;
            }
            drawLane(lane);
        });
        owner.later(seconds(config.laneWarningSeconds()), () -> laneWork.run(() -> {
            if (!lane.indicator.isValid() || !lanes.contains(lane) || !isParticipant(target)) {
                owner.close();
                return;
            }
            if (!arena.laneSafe(lane, lanes.stream().filter(other -> other != lane).toList(),
                    source.getWorld().getPlayers().stream().filter(arena::participant).toList())) {
                lane.indicator.remove();
                lanes.remove(lane);
                refresh[0].cancel();
                owner.close();
                return;
            }
            lane.active = true;
            lane.age = 0;
            drawLane(lane);
            final Scheduler.Task[] damage = new Scheduler.Task[1];
            // Expiry wins over a cadence pulse on the same server tick: the lifetime is [start, end).
            laneWork.later(seconds(config.laneLifetimeSeconds()), () -> {
                damage[0].cancel();
                refresh[0].cancel();
                lane.indicator.remove();
                lanes.remove(lane);
                laneWork.close();
            });
            damage[0] = laneWork.repeating(Duration.ZERO, seconds(config.laneDamageCadenceSeconds()), () -> {
                if (!lane.indicator.isValid() || !lanes.contains(lane)) {
                    damage[0].cancel();
                    return;
                }
                for (Player player : source.getWorld().getPlayers()) {
                    if (dragon != source || !hunting) {
                        break;
                    }
                    if (isParticipant(player) && lane.contains(player.getLocation(), 0)) {
                        damage(player, source, config.laneDamage(), AttackFamily.DIVE, false);
                    }
                }
            });
            owner.close();
        }));
    }

    private void markPrey() {
        startAction(DebugAttack.PREY, this::markPrey);
    }

    private void warnBombardment() {
        startAction(DebugAttack.BOMBARDMENT, owner -> {
            EnderDragon source = dragon;
            var grounds = attackTargets().stream().map(target -> {
                Location feet = target.getLocation();
                Location ground = AttackSurface.column(feet, 0, feet.getBlockY() - feet.getWorld().getMinHeight());
                // Void columns still get a locked warning; no invented floor, bounded cleanup below.
                return ground == null ? feet : ground;
            }).toList();
            var participants = grounds.isEmpty() ? List.<Player>of() : attackParticipants();
            int[] remaining = {grounds.size()};
            for (Location ground : grounds) {
                EncounterWork shot = owner.child(() -> {
                    if (--remaining[0] == 0) {
                        owner.close();
                    }
                });
                shot.run(() -> {
                    warnBombardment(ground, shot, participants);
                    shot.later(seconds(config.bombardmentWarningSeconds()),
                            () -> resolveBombardment(ground, source, shot));
                });
            }
        });
    }

    /** Resolves once on the warned tick; the highest footing in the column is the ceiling. */
    private void resolveBombardment(Location ground, EnderDragon source, EncounterWork shot) {
        if (shot.isClosed() || dragon != source || !attacking()) {
            shot.close();
            return;
        }
        Location impact = AttackSurface.column(ground.clone().add(0, BOMBARDMENT_CEILING, 0), 0, BOMBARDMENT_CEILING);
        if (impact == null) {
            impact = ground;
        }
        Location center = impact;
        var participants = source.getWorld().getPlayers().stream().filter(arena::participant).toList();
        participants.stream().limit(64).forEach(player -> {
            CrownParticles.spawn(player, Particle.EXPLOSION, center.clone().add(0, 0.5, 0), 4, 1.5, 1.5, 1.5, 0);
            player.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.4f);
        });
        for (Player player : participants) {
            // Damage invokes public combat events, which can synchronously end this attempt.
            if (shot.isClosed() || dragon != source) {
                break;
            }
            if (isParticipant(player)
                    && arena.inBombardment(player.getLocation(), center, config.bombardmentRadius())) {
                damage(player, source, config.bombardmentDamage(), AttackFamily.BOMBARDMENT, true);
            }
        }
        if (!shot.isClosed() && dragon == source) {
            Location crater = AttackSurface.column(center, 1, 4);
            if (crater != null) {
                impactTerrain(crater, config.bombardmentRadius(), 1);
                Location pool = AttackSurface.column(center, 1, 4);
                if (pool != null) {
                    depositBreathPool(pool, config.bombardmentRadius(), 6);
                }
            }
        }
        shot.close();
    }

    private void warnBombardment(Location ground, EncounterWork shot, List<Player> participants) {
        TextDisplay warning = ground.getWorld().spawn(ground.clone().add(0, 1.5, 0), TextDisplay.class);
        shot.own(warning, "rain-warning");
        battles.faceWarningToViewer(warning);
        if (shot.isClosed() || !warning.isValid()) {
            throw new IllegalStateException("Bombardment warning unavailable");
        }
        warning.text(Component.empty());
        Location[] ring = bombardmentRing(ground);
        drawBombardment(ring);
        drawFallingBombardment(ground, 0);
        for (Player player : participants) {
            player.playSound(ground, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.4f);
        }
        int[] pulses = {0};
        Scheduler.Task refresh = shot.repeating(Duration.ofMillis(50), Duration.ofMillis(50), () -> {
            if (!warning.isValid()) {
                shot.close();
                return;
            }
            if (++pulses[0] % 5 == 0) {
                drawBombardment(ring);
            }
            drawFallingBombardment(ground, pulses[0] * 0.05 / config.bombardmentWarningSeconds());
        });
        shot.later(seconds(config.bombardmentWarningSeconds()), () -> {
            refresh.cancel();
            warning.remove();
        });
    }

    /** Main completion closes only this child; deposited hazards are sibling Encounter work. */
    private void startAction(DebugAttack attack, java.util.function.Consumer<EncounterWork> setup) {
        if (mainWork != null || attackWork == null) {
            return;
        }
        EncounterWork owner = attackWork.child(() -> {
        });
        boolean[] setupComplete = {false};
        owner.onCleanup(() -> {
            if (mainWork == owner) {
                if (mainAttack == DebugAttack.LANDING) {
                    nextLanding = encounterTicks + Math.round(config.landingCadenceSeconds() * 20);
                    landingNeedsRangedTurn = true;
                }
                mainWork = null;
                mainAttack = null;
                if (rotation != null) {
                    // A rejected/failed setup consumes its turn, but must not cause a full idle combat gap.
                    int minimum = setupComplete[0] ? (int) Math.round(config.attackGapMinSeconds() * 20) : 20;
                    int maximum = setupComplete[0] ? (int) Math.round(config.attackGapMaxSeconds() * 20) : 20;
                    rotation.completed(encounterTicks, minimum, maximum);
                }
            }
        });
        mainWork = owner;
        mainAttack = attack;
        owner.run(() -> {
            setup.accept(owner);
            setupComplete[0] = owner.hasWork();
            if (!setupComplete[0]) {
                owner.close();
            }
        });
    }

    private void markPrey(EncounterWork owner) {
        if (flight != null) {
            return;
        }
        // Main actions serialize; sibling pools do not occupy the main-action slot.
        if (!attacking() || landingRequested || landingDue || !marks.isEmpty() || pendingArea()
                || !lanes.isEmpty()) {
            return;
        }
        var targets = attackTargets();
        if (targets.isEmpty()) {
            return;
        }
        EnderDragon source = dragon;
        int count = (int) Math.ceil(scalingPopulation() * config.preyPercentage() / 100);
        for (int index = 0; index < Math.min(count, targets.size()); index++) {
            Player target = targets.get(Math.floorMod(targetCursor++, targets.size()));
            TextDisplay mark = source.getWorld().spawn(target.getLocation().add(0, 2.5, 0), TextDisplay.class);
            if (owner.isClosed() || dragon != source || !attacking() || !mark.isValid()) {
                mark.remove();
                break;
            }
            owner.own(mark, "prey");
            owner.onCleanup(() -> {
                marks.remove(target.getUniqueId(), mark);
                if (target.isOnline()) {
                    target.sendActionBar(Component.empty());
                }
            });
            battles.faceWarningToViewer(mark);
            if (owner.isClosed()) {
                return;
            }
            marks.put(target.getUniqueId(), mark);
            final double[] age = {0};
            String initialLabel = preyTimerLabel(config.preyCountdownSeconds());
            final String[] lastLabel = {initialLabel};
            Component timer = Component.text(initialLabel, NamedTextColor.GOLD);
            mark.text(timer);
            target.sendActionBar(timer);
            target.playSound(target.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.4f);
            final Scheduler.Task[] refresh = new Scheduler.Task[1];
            final int[] pulses = {0};
            final boolean[] circleLocked = {false};
            final Location[] lockedGround = {null};
            final Location[] lockedMarkPos = {null};
            final HuntArea[] lockedArea = {null};
            refresh[0] = owner.repeating(Duration.ofMillis(50), Duration.ofMillis(50), () -> {
                if (!isParticipant(target) || !mark.isValid()) {
                    cancelMark(target);
                    refresh[0].cancel();
                    return;
                }
                age[0] += 0.05;
                double remaining = Math.max(0, config.preyCountdownSeconds() - age[0]);
                if (!circleLocked[0] && remaining <= 1.0000001) {
                    circleLocked[0] = true;
                    Location ground = arena.groundBelow(target.getLocation());
                    if (ground != null) {
                        lockedGround[0] = ground.clone();
                        lockedMarkPos[0] = lockedGround[0].clone().add(0, 2.5, 0);
                        lockedArea[0] = new HuntArea(lockedGround[0], config.poolRadius());
                    }
                }
                if (!circleLocked[0]) {
                    if (!target.getWorld().equals(mark.getWorld()) || target.getX() != mark.getX()
                            || target.getY() + 2.5 != mark.getY() || target.getZ() != mark.getZ()) {
                        mark.teleport(target.getLocation().add(0, 2.5, 0));
                    }
                } else if (lockedMarkPos[0] != null) {
                    Location desired = lockedMarkPos[0];
                    if (!desired.getWorld().equals(mark.getWorld()) || desired.getX() != mark.getX()
                            || desired.getY() != mark.getY() || desired.getZ() != mark.getZ()) {
                        mark.teleport(desired);
                    }
                }
                if (++pulses[0] % 2 == 0) {
                    String nextLabel = preyTimerLabel(remaining);
                    if (!nextLabel.equals(lastLabel[0])) {
                        lastLabel[0] = nextLabel;
                        Component nextTimer = Component.text(nextLabel, NamedTextColor.GOLD);
                        mark.text(nextTimer);
                        target.sendActionBar(nextTimer);
                    }
                    if (circleLocked[0]) {
                        if (lockedArea[0] != null) {
                            drawAreaRing(lockedArea[0], Particle.FLAME);
                        }
                    } else {
                        Location ground = arena.groundBelow(target.getLocation());
                        if (ground != null) {
                            drawAreaRing(new HuntArea(ground, config.poolRadius()), Particle.FLAME);
                        }
                    }
                }
            });
            owner.later(seconds(config.preyCountdownSeconds()), () -> {
                boolean valid = isParticipant(target) && mark.isValid() && marks.containsValue(mark);
                mark.remove();
                marks.remove(target.getUniqueId(), mark);
                if (target.isOnline()) {
                    target.sendActionBar(Component.empty());
                }
                refresh[0].cancel();
                if (!valid || landingRequested) {
                    return;
                }
                Location ground = circleLocked[0] ? lockedGround[0] : arena.groundBelow(target.getLocation());
                if (ground == null) {
                    server.getLogger().fine("[Shattered Crown] Prey pool skipped: no nearby footing");
                    return;
                }
                var pool = new HuntArea(ground, config.poolRadius());
                if (config.movementAttacks() && !arena.surface(pool)) {
                    return;
                }
                var participants = source.getWorld().getPlayers().stream().filter(arena::participant).toList();
                var combined = new ArrayList<>(areas);
                combined.add(pool);
                if (arena.poolsSafe(combined, lanes, participants, config.preyCountdownSeconds())) {
                    activatePool(pool, source, poolLifetime());
                } else {
                    server.getLogger().fine("[Shattered Crown] Prey pool skipped: geometry or hazard overlap");
                }
            });
        }
        owner.later(seconds(config.preyCountdownSeconds()), owner::close);
    }

    /** Shared Prey/Bombardment hazard, with effect-specific geometry and lifetime but unchanged raw pool damage.
     * Returns false when there is no live owner, footing or a startup failure. Call on the server thread.
     */
    public boolean depositBreathPool(Location ground, double radius, double lifetimeSeconds) {
        if (!Double.isFinite(radius) || radius <= 0 || radius > 32
                || !Double.isFinite(lifetimeSeconds) || lifetimeSeconds <= 0 || lifetimeSeconds > 120) {
            throw new IllegalArgumentException("Breath pools require radius (0,32] and lifetime (0,120] seconds");
        }
        if (closed || dragon == null || attackWork == null || attackWork.isClosed() || !arena.contains(ground)) {
            return false;
        }
        var pool = new HuntArea(ground, radius);
        if (config.movementAttacks() && !arena.surface(pool)) {
            return false;
        }
        return activatePool(pool, dragon, lifetimeSeconds);
    }

    private boolean activatePool(HuntArea pool, EnderDragon source, double lifetimeSeconds) {
        EncounterWork poolWork = attackWork.child(() -> {
            areas.remove(pool);
            pools.remove(pool);
            if (pool.indicator != null) {
                pool.indicator.remove();
            }
        });
        hazards.add(poolWork);
        poolWork.onCleanup(() -> hazards.remove(poolWork));
        poolWork.run(() -> {
            pool.indicator = source.getWorld().spawn(pool.center.clone().add(0, 1.5, 0), TextDisplay.class);
            if (poolWork.isClosed() || dragon != source || !pool.indicator.isValid()) {
                pool.indicator.remove();
                poolWork.close();
                return;
            }
            poolWork.own(pool.indicator, "pool");
            battles.faceWarningToViewer(pool.indicator);
            if (poolWork.isClosed()) {
                return;
            }
            areas.add(pool);
            pools.add(pool);
            drawAreaRing(pool, Particle.DRAGON_BREATH);
            drawPool(pool);
            source.getWorld().playSound(pool.center, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 1.0f, 0.7f);
            poolWork.later(seconds(lifetimeSeconds), poolWork::close);
            poolWork.repeating(Duration.ofMillis(250), Duration.ofMillis(250), () -> {
                if (!pool.indicator.isValid()) {
                    poolWork.close();
                    return;
                }
                drawAreaRing(pool, Particle.DRAGON_BREATH);
                drawPool(pool);
            });
            poolWork.repeating(Duration.ZERO, seconds(config.poolDamageCadenceSeconds()), () -> {
                if (!pool.indicator.isValid()) {
                    poolWork.close();
                    return;
                }
                for (Player recipient : source.getWorld().getPlayers()) {
                    if (dragon != source || poolWork.isClosed()) {
                        break;
                    }
                    if (isParticipant(recipient) && pool.contains(recipient.getLocation(), 0)
                            && !poolCooldowns.containsKey(recipient.getUniqueId())) {
                        UUID id = recipient.getUniqueId();
                        // One rolling cooldown across sibling hazards, not one independent clock per pool.
                        poolCooldowns.put(id, encounterTicks
                                + (long) Math.ceil(Math.max(1, config.poolDamageCadenceSeconds()) * 20));
                        damage(recipient, source, config.poolDamage(), AttackFamily.PREY, false);
                    }
                }
            });
        });
        return !poolWork.isClosed();
    }

    private List<Player> particleViewers(World world) {
        List<Player> players = world.getPlayers();
        List<Player> viewers = new ArrayList<>(Math.min(players.size(), 64));
        for (Player player : players) {
            if (arena.participant(player)) {
                viewers.add(player);
                if (viewers.size() == 64) {
                    break;
                }
            }
        }
        return viewers;
    }

    private void drawAreaRing(HuntArea area, Particle particle) {
        List<Player> viewers = particleViewers(dragon.getWorld());
        if (viewers.isEmpty()) {
            return;
        }
        Location[] points = area.ringPoints();
        for (Player player : viewers) {
            for (Location spot : points) {
                CrownParticles.spawn(player, particle, spot, 1, 0, 0, 0, 0);
            }
        }
    }

    private void dive(BreathLane lane, Player target, EncounterWork owner) {
        DivePath path = new DivePath(lane);
        Location start = path.approachStart;
        if (!path.fits(arena)) {
            return;
        }
        EnderDragon source = dragon;
        owner.onCleanup(() -> lanes.remove(lane));
        lanes.add(lane);
        ownDragonPhase();
        flight = new DragonFlight(source, battles, owner,
                () -> dragon == source && attacking() && isParticipant(target)
                        && (lane.indicator == null || lane.indicator.isValid())
                        && (lane.surface == null || lane.surface.unchanged()),
                () -> {
                    flight = null;
                    lanes.remove(lane);
                    owner.close();
                });
        DragonFlight movement = flight;
        Location origin = source.getLocation();
        int warningTicks = (int) Math.ceil(config.laneWarningSeconds() * 20);
        if (origin.distance(start) > warningTicks * 8) {
            // ponytail: stage only out-of-range approaches; the visible warning still lasts exactly its configured time.
            double approachSeconds = Math.ceil(origin.distance(start) / 7.5) / 20;
            movement.start(t -> DragonFlight.between(origin, start, t), approachSeconds, position -> {
            }, () -> beginDiveWarning(lane, owner, path, source, movement));
        } else {
            beginDiveWarning(lane, owner, path, source, movement);
        }
    }

    private void beginDiveWarning(BreathLane lane, EncounterWork owner, DivePath path, EnderDragon source,
            DragonFlight movement) {
        lane.indicator = source.getWorld().spawn(lane.center.clone().add(0, 1.5, 0), TextDisplay.class);
        if (owner.isClosed() || !lane.indicator.isValid() || dragon != source || !attacking()) {
            lane.indicator.remove();
            movement.close();
            return;
        }
        owner.own(lane.indicator, "lane");
        battles.faceWarningToViewer(lane.indicator);
        if (owner.isClosed()) {
            return;
        }
        // Keep the display valid for flight/scope watchdogs without showing warning or lifetime countdowns.
        lane.indicator.text(Component.empty());
        drawLane(lane);
        attackTargets().forEach(player -> player.playSound(lane.center, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.4f));
        Location origin = source.getLocation();
        movement.start(t -> DragonFlight.between(origin, path.approachStart, t), config.laneWarningSeconds(),
                position -> {
                    lane.age += 0.05;
                    if (Math.round(lane.age * 20) % 5 != 0) {
                        return;
                    }
                    drawLane(lane);
                }, () -> {
                    if (!arena.laneSafe(lane, List.of(), source.getWorld().getPlayers().stream()
                            .filter(arena::participant).toList())) {
                        movement.close();
                        return;
                    }
                    movement.start(t -> DragonFlight.between(path.approachStart, path.groundStart, t), 1, position -> {
                        lane.age += 0.05;
                        if (Math.round(lane.age * 20) % 5 == 0) {
                            drawLane(lane);
                        }
                    }, () -> beginDivePass(lane, path, source, movement));
                });
    }

    private void beginDivePass(BreathLane lane, DivePath path, EnderDragon source, DragonFlight movement) {
        if (!arena.laneSafe(lane, List.of(), source.getWorld().getPlayers().stream()
                .filter(arena::participant).toList())) {
            movement.close();
            return;
        }
        lane.active = true;
        lane.age = config.laneLifetimeSeconds() - config.divePassSeconds();
        Set<UUID> hit = new HashSet<>();
        movement.start(path::ground, config.divePassSeconds(), position -> {
            lane.age += 0.05;
            if (Math.round(lane.age * 20) % 5 == 0) {
                drawLane(lane);
            }
            Location ground = lane.surface == null ? lane.center : lane.surface.project(position);
            if (ground == null || position.getY() > ground.getY() + 5) {
                return;
            }
            for (Player player : source.getWorld().getPlayers()) {
                if (dragon != source || flight != movement || !attacking()) {
                    break;
                }
                if (isParticipant(player) && lane.contains(player.getLocation(), 0)
                        && Math.abs((lane.eastWest ? player.getX() - position.getX()
                                : player.getZ() - position.getZ())) <= 2
                        && hit.add(player.getUniqueId())) {
                    flightHit(player, source, config.laneDamage(), position, AttackFamily.DIVE);
                }
            }
        }, () -> movement.start(t -> DragonFlight.between(path.groundEnd, path.climbEnd, t),
                config.diveClimbSeconds(), position -> {
                }, movement::close));
    }

    private void smash() {
        if (debugAttack == null && !unlockedAttacks().contains(AttackFamily.SMASH)) {
            return;
        }
        startAction(DebugAttack.SMASH, this::smash);
    }

    private void smash(EncounterWork owner) {
        var targets = attackTargets();
        if (targets.isEmpty()) {
            return;
        }
        Player target = targets.get(Math.floorMod(targetCursor++, targets.size()));
        Location ground = arena.groundBelow(target.getLocation());
        double radius = Math.min(config.sweepRadius(), 8);
        double warning = config.sweepWarningSeconds();
        if (ground == null) {
            return;
        }
        HuntArea area = new HuntArea(ground, radius);
        if (!arena.surface(area)) {
            return;
        }
        Location above = ground.clone().add(0, 18, 0);
        if (!arena.contains(above) || !arena.areaSafe(area, areas, lanes, attackParticipants(), warning)) {
            return;
        }
        EnderDragon source = dragon;
        area.indicator = source.getWorld().spawn(ground.clone().add(0, 1.5, 0), TextDisplay.class);
        if (owner.isClosed() || !area.indicator.isValid() || dragon != source || !attacking()) {
            area.indicator.remove();
            return;
        }
        owner.own(area.indicator, "sweep");
        owner.onCleanup(() -> areas.remove(area));
        battles.faceWarningToViewer(area.indicator);
        if (owner.isClosed()) {
            return;
        }
        areas.add(area);
        ownDragonPhase();
        flight = new DragonFlight(source, battles, owner,
                () -> dragon == source && attacking() && isParticipant(target) && area.indicator.isValid(), () -> {
                    flight = null;
                    areas.remove(area);
                    owner.close();
                });
        DragonFlight movement = flight;
        Location origin = source.getLocation();
        if (origin.distance(above) > warning * 20 * 8) {
            double approachSeconds = Math.ceil(origin.distance(above) / 7.5) / 20;
            movement.start(t -> DragonFlight.between(origin, above, t), approachSeconds, position -> {
            }, () -> beginSmashWarning(owner, area, ground, above, source, movement, warning));
        } else {
            beginSmashWarning(owner, area, ground, above, source, movement, warning);
        }
    }

    private void beginSmashWarning(EncounterWork owner, HuntArea area, Location ground, Location above,
            EnderDragon source, DragonFlight movement, double warning) {
        area.indicator
                .text(Component.text(String.format(java.util.Locale.ROOT, "%.1fs", warning), NamedTextColor.GOLD));
        drawAreaRing(area, Particle.FLAME);
        attackTargets().forEach(player -> player.playSound(ground, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 0.6f));
        Location origin = source.getLocation();
        movement.start(t -> DragonFlight.between(origin, above, t), warning, position -> {
            area.age += 0.05;
            if (Math.round(area.age * 20) % 5 != 0) {
                return;
            }
            area.indicator.text(Component.text(String.format(java.util.Locale.ROOT, "%.1fs",
                    Math.max(0, warning - area.age)), NamedTextColor.GOLD));
            drawAreaRing(area, Particle.FLAME);
        }, () -> {
            if (!arena.areaSafe(area, List.of(), List.of(), source.getWorld().getPlayers().stream()
                    .filter(arena::participant).toList(), warning)) {
                movement.close();
                return;
            }
            Location impact = ground.clone().add(0, 2, 0);
            movement.start(t -> DragonFlight.between(above, impact, t * t), 1,
                    position -> drawAreaRing(area, Particle.FLAME), () -> {
                        if (!arena.areaSafe(area, List.of(), List.of(), source.getWorld().getPlayers().stream()
                                .filter(arena::participant).toList(), warning)) {
                            movement.close();
                            return;
                        }
                        drawAreaRing(area, Particle.EXPLOSION);
                        source.getWorld().getPlayers().stream().filter(arena::participant).limit(64).forEach(player -> {
                            player.spawnParticle(Particle.EXPLOSION_EMITTER, ground, 1, 0, 0, 0, 0);
                            player.spawnParticle(Particle.BLOCK, ground.clone().add(0, 0.5, 0), 80,
                                    area.radius / 3, 0.5, area.radius / 3, 0.1,
                                    ground.getBlock().getRelative(0, -1, 0).getBlockData());
                        });
                        source.getWorld().playSound(ground, Sound.ENTITY_GENERIC_EXPLODE, 2, 0.6f);
                        impactTerrain(ground, config.smashCraterRadius(), config.smashCraterDepth());
                        for (Player player : source.getWorld().getPlayers()) {
                            if (dragon != source || flight != movement || !attacking()) {
                                break;
                            }
                            if (isParticipant(player) && area.contains(player.getLocation(), 0)) {
                                flightHit(player, source,
                                        config.sweepDamage() * area.smashDamageScale(player.getLocation()),
                                        ground, AttackFamily.SMASH);
                            }
                        }
                        if (owner.isClosed() || movement.isClosed()) {
                            return;
                        }
                        startSmashShockwave(ground, source);
                        // Keep the owned display valid for the flight watchdog, but hide the completed warning.
                        area.indicator.text(Component.empty());
                        movement.start(t -> impact.clone(), 5, position -> {
                        }, () -> climb(movement, source));
                    });
        });
    }

    private void startSmashShockwave(Location center, EnderDragon source) {
        // Tuned waves may outlive recovery/climb; main completion must not truncate their travel.
        EncounterWork wave = attackWork.child(() -> {
        });
        hazards.add(wave);
        wave.onCleanup(() -> hazards.remove(wave));
        Set<UUID> hit = new HashSet<>();
        double maxRadius = config.smashShockwaveRadius();
        int durationTicks = (int) Math.ceil(config.smashShockwaveSeconds() * 20);
        int[] tick = {0};
        wave.repeating(Duration.ofMillis(50), Duration.ofMillis(50), () -> {
            if (dragon != source || !attacking()) {
                wave.close();
                return;
            }
            // ponytail: reuse the existing six-block local terrain projection.
            double previous = tick[0] * maxRadius / durationTicks;
            double radius = ++tick[0] * maxRadius / durationTicks;
            if (tick[0] == 1 || tick[0] % 2 == 0) {
                List<Player> viewers = particleViewers(source.getWorld());
                if (!viewers.isEmpty()) {
                    int points = Math.max(16, (int) Math.ceil(2 * Math.PI * radius));
                    for (int point = 0; point < points; point++) {
                        double angle = point * 2 * Math.PI / points;
                        Location ground = shockwaveGround(center, center.getX() + Math.cos(angle) * radius,
                                center.getZ() + Math.sin(angle) * radius);
                        if (ground != null) {
                            ground.add(0, 0.15, 0);
                            for (Player viewer : viewers) {
                                CrownParticles.spawn(viewer, Particle.DUST, ground, 1, 0, 0, 0, 0);
                            }
                        }
                    }
                }
            }
            for (Player player : source.getWorld().getPlayers()) {
                if (wave.isClosed() || dragon != source || !attacking()) {
                    return;
                }
                if (!isParticipant(player) || hit.contains(player.getUniqueId())) {
                    continue;
                }
                Location feet = player.getLocation();
                double distance = Math.hypot(feet.getX() - center.getX(), feet.getZ() - center.getZ());
                if (distance < previous - 0.3 || distance > radius + 0.3 || distance >= maxRadius) {
                    continue;
                }
                Location ground = shockwaveGround(center, feet.getX(), feet.getZ());
                if (ground != null && feet.getY() >= ground.getY() - 0.3 && feet.getY() <= ground.getY() + 0.6
                        && hit.add(player.getUniqueId())) {
                    double amount = config.sweepDamage() * config.smashShockwaveDamagePercentage() / 100
                            * (1 - distance / maxRadius);
                    if (amount > 0) {
                        double health = player.getHealth();
                        damage(player, source, amount, AttackFamily.SMASH, true);
                        if (!wave.isClosed() && dragon == source && attacking() && isParticipant(player)
                                && player.getHealth() < health && config.smashShockwaveKnockback() > 0) {
                            knockback(player, center, config.smashShockwaveKnockback(), 0.4);
                        }
                    }
                }
            }
            if (tick[0] >= durationTicks) {
                wave.close();
            }
        });
    }

    private Location shockwaveGround(Location center, double x, double z) {
        World world = center.getWorld();
        if (!world.isChunkLoaded(Location.locToBlock(x) >> 4, Location.locToBlock(z) >> 4)) {
            return null;
        }
        Location ground = AttackSurface.column(new Location(world, x, center.getY(), z), 6, 6);
        return ground != null && arena.contains(ground) ? ground : null;
    }

    private void climb(DragonFlight movement, EnderDragon source) {
        climb(movement, source, 2);
    }

    /** Shared Smash/Bombardment terrain work is a sibling hazard, never a main-completion dependency. */
    void impactTerrain(Location center, double radius, int depth) {
        if (attackWork == null || attackWork.isClosed()) {
            return;
        }
        EncounterWork terrain = attackWork.child(() -> {
        });
        hazards.add(terrain);
        terrain.onCleanup(() -> hazards.remove(terrain));
        terrain.run(() -> {
            TerrainImpact.apply(center, radius, depth, config.debrisLifetimeSeconds(), terrain);
            terrain.later(seconds(config.debrisLifetimeSeconds()), terrain::close);
        });
    }

    private void climb(DragonFlight movement, EnderDragon source, double duration) {
        Location origin = source.getLocation();
        Location end = origin.clone().add(0, 16, 0);
        if (!arena.contains(end)) {
            movement.close();
            return;
        }
        movement.start(t -> DragonFlight.between(origin, end, t), duration, position -> {
        }, movement::close);
    }

    private void flightHit(Player player, EnderDragon source, double amount, Location center, AttackFamily attack) {
        double health = player.getHealth();
        flightDamage = true;
        try {
            damage(player, source, amount, attack, true);
        } finally {
            flightDamage = false;
        }
        if (dragon == source && flight != null && attacking() && isParticipant(player) && player.getHealth() < health) {
            double vertical = attack == AttackFamily.DIVE ? config.diveVerticalKnockback()
                    : config.smashVerticalKnockback();
            knockback(player, center, config.sweepKnockback(), vertical);
        }
    }

    private void knockback(Player player, Location center, double strength, double vertical) {
        var direction = player.getLocation().toVector().subtract(center.toVector()).setY(0);
        if (direction.lengthSquared() < 0.001) {
            direction.setX(1);
        }
        player.setVelocity(direction.normalize().multiply(strength).setY(vertical));
    }

    private void damage(Player player, EnderDragon source, double amount, AttackFamily attack, boolean reference) {
        // ponytail: Paper fires death synchronously inside damage; no lasting last-hit attribution to expire.
        AttackDamage previous = attackDamage;
        attackDamage = new AttackDamage(player, source, attack);
        try {
            if (reference) {
                battles.referenceDamage(player, source, amount);
            } else {
                battles.bombardmentDamage(player, source, amount);
            }
        } finally {
            attackDamage = previous;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFlightContact(EntityDamageByEntityEvent event) {
        if (flight != null && !flightDamage
                && event.getDamageSource().getDamageType() != org.bukkit.damage.DamageType.DRAGON_BREATH
                && (event.getDamager().equals(dragon)
                        || event.getDamager() instanceof ComplexEntityPart part && part.getParent().equals(dragon))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFlightTerrain(org.bukkit.event.entity.EntityExplodeEvent event) {
        if (flight != null && event.getEntity().equals(dragon)) {
            event.setCancelled(true);
        }
    }

    /** Ghast fireballs hurt players but never break terrain or light fires. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDefenderFireball(org.bukkit.event.entity.EntityExplodeEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.LargeFireball && ownsCombatant(event.getEntity())) {
            event.blockList().clear();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDefenderFireballPrime(org.bukkit.event.entity.ExplosionPrimeEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.LargeFireball && ownsCombatant(event.getEntity())) {
            event.setFire(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFlightPush(io.papermc.paper.event.entity.EntityKnockbackEvent event) {
        if (dragon == null && combatOwners.isEmpty() && anchors.isEmpty()
                && (!(event.getEntity() instanceof Player) || !isManagedWorld(event.getEntity().getWorld()))) {
            return;
        }
        if (event instanceof io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent pushed) {
            Entity source = pushed.getPushedBy() instanceof ComplexEntityPart part ? part.getParent()
                    : pushed.getPushedBy();
            if ((flight != null || openingGrace()) && source.equals(dragon)
                    || encounterEnemy(source) && event.getEntity() instanceof Player player
                            && (isProtectedArrival(player.getLocation()) || dragon != null && !isParticipant(player))) {
                event.setCancelled(true);
            }
        }
    }

    private void drawPool(HuntArea pool) {
        List<Player> viewers = particleViewers(dragon.getWorld());
        if (viewers.isEmpty()) {
            return;
        }
        // Resample a uniform filled disk each refresh so particles don't form persistent columns.
        List<Location> points = new ArrayList<>(64);
        var random = ThreadLocalRandom.current();
        for (int point = 0; point < 64; point++) {
            double radius = pool.radius * Math.sqrt(random.nextDouble());
            Location spot = arena.groundBelow(pool.point(random.nextDouble() * Math.PI * 2, radius));
            if (spot != null) {
                points.add(spot.add(0, 0.35, 0));
            }
        }
        for (Player player : viewers) {
            for (Location spot : points) {
                CrownParticles.spawn(player, Particle.DRAGON_BREATH, spot, 1, 0, 0.15, 0, 0);
            }
        }
    }

    private void warnSweep() {
        if (config.movementAttacks()) {
            smash();
        } else {
            startAction(DebugAttack.SMASH, this::warnSweep);
        }
    }

    private void warnSweep(EncounterWork owner) {
        if (flight != null) {
            return;
        }
        if (!hunting || landingRequested || landingDue || !marks.isEmpty() || pendingArea() || !lanes.isEmpty()) {
            return;
        }
        EnderDragon source = dragon;
        Location ground = source.getLocation();
        ground.setY(ground.getWorld().getHighestBlockYAt(ground.getBlockX(), ground.getBlockZ()) + 1);
        if (Math.abs(source.getLocation().getY() - ground.getY()) > 24) {
            return;
        }
        var sweep = new HuntArea(ground, config.sweepRadius(), ground.getYaw(), config.sweepAngle());
        var participants = source.getWorld().getPlayers().stream().filter(arena::participant).toList();
        if (participants.stream().noneMatch(player -> sweep.contains(player.getLocation(), 1))
                || !arena.areaSafe(sweep, areas, lanes, participants, config.sweepWarningSeconds())) {
            return;
        }
        sweep.indicator = source.getWorld().spawn(sweep.center.clone().add(0, 1.5, 0), TextDisplay.class);
        if (owner.isClosed() || dragon != source || !hunting || !sweep.indicator.isValid()) {
            sweep.indicator.remove();
            return;
        }
        owner.own(sweep.indicator, "sweep");
        owner.onCleanup(() -> areas.remove(sweep));
        battles.faceWarningToViewer(sweep.indicator);
        if (owner.isClosed()) {
            return;
        }
        areas.add(sweep);
        participants.forEach(player -> {
            player.playSound(sweep.center, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.4f);
        });
        drawAreaRing(sweep, Particle.FLAME);
        final Scheduler.Task[] refresh = new Scheduler.Task[1];
        refresh[0] = owner.repeating(Duration.ofMillis(250), Duration.ofMillis(250), () -> {
            if (!sweep.indicator.isValid()) {
                areas.remove(sweep);
                refresh[0].cancel();
                owner.close();
                return;
            }
            sweep.age += 0.25;
            drawAreaRing(sweep, Particle.FLAME);
        });
        owner.later(seconds(config.sweepWarningSeconds()), () -> {
            boolean visible = sweep.indicator.isValid() && areas.contains(sweep);
            sweep.indicator.remove();
            areas.remove(sweep);
            refresh[0].cancel();
            if (!visible || !arena.areaSafe(sweep, areas, lanes,
                    source.getWorld().getPlayers().stream().filter(arena::participant).toList(),
                    config.sweepWarningSeconds())) {
                return;
            }
            drawAreaRing(sweep, Particle.SWEEP_ATTACK);
            for (Player recipient : source.getWorld().getPlayers()) {
                if (dragon != source || !hunting) {
                    break;
                }
                if (isParticipant(recipient) && sweep.contains(recipient.getLocation(), 0)) {
                    double before = recipient.getHealth();
                    damage(recipient, source, config.sweepDamage(), AttackFamily.SMASH, false);
                    // Native cancellation/armor/invulnerability is authoritative; no successful damage, no shove.
                    if (dragon == source && hunting && isParticipant(recipient) && recipient.getHealth() < before) {
                        var velocity = recipient.getLocation().toVector().subtract(sweep.center.toVector()).setY(0);
                        if (velocity.lengthSquared() < 1e-9) {
                            velocity =
                                    new org.bukkit.util.Vector(Math.cos(sweep.direction), 0, Math.sin(sweep.direction));
                        }
                        recipient.setVelocity(velocity.normalize().multiply(config.sweepKnockback())
                                .setY(config.sweepKnockback() / 3));
                    }
                }
            }
        });
        owner.later(seconds(config.sweepWarningSeconds()), owner::close);
    }

    private void drawLane(BreathLane lane) {
        if (!config.movementAttacks() && debugAttack != DebugAttack.DIVE) {
            return;
        }
        List<Player> viewers = particleViewers(dragon.getWorld());
        if (viewers.isEmpty()) {
            return;
        }
        Location[] edges = lane.edgePoints();
        for (Player player : viewers) {
            for (Location edge : edges) {
                CrownParticles.spawn(player, Particle.FLAME, edge, 1, 0, 0, 0, 0);
            }
        }
    }

    private Location[] bombardmentRing(Location impact) {
        double radius = config.bombardmentRadius();
        Location[] ring = new Location[32];
        for (int point = 0; point < 32; point++) {
            double angle = point * Math.PI * 2 / 32;
            ring[point] = impact.clone().add(Math.cos(angle) * radius, 0.15, Math.sin(angle) * radius);
        }
        return ring;
    }

    private void drawBombardment(Location[] ring) {
        List<Player> viewers = particleViewers(dragon.getWorld());
        if (viewers.isEmpty()) {
            return;
        }
        for (Player player : viewers) {
            for (Location spot : ring) {
                CrownParticles.spawn(player, Particle.FLAME, spot, 1, 0, 0, 0, 0);
            }
        }
    }

    private void drawFallingBombardment(Location impact, double progress) {
        List<Player> viewers = particleViewers(dragon.getWorld());
        if (viewers.isEmpty()) {
            return;
        }
        double top = Math.min(impact.getY() + BOMBARDMENT_CEILING, impact.getWorld().getMaxHeight() - 1);
        Location flame = impact.clone();
        flame.setY(top + (impact.getY() + 0.5 - top) * Math.min(1, progress));
        // ponytail: cosmetic tube; impact resolution is the single damage path.
        for (Player player : viewers) {
            CrownParticles.spawn(player, Particle.FLAME, flame, 8, 0.15, 0.15, 0.15, 0);
            // Dust appears immediately; portal particles grow slowly into view.
            CrownParticles.spawn(player, Particle.DUST, flame, 2, 0.15, 0.15, 0.15, 0);
        }
    }

    private void stopBombardments() {
        if (bombardmentCadence != null) {
            bombardmentCadence.cancel();
            bombardmentCadence = null;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        unavailableWorlds.add(event.getWorld().getUID());
        if (event.getWorld().getUID().equals(populationWorld)) {
            populationWorld = null;
            entryPopulation = 0;
        }
        if (dragon != null && dragon.getWorld().equals(event.getWorld())) {
            cleanup(false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldLoad(WorldLoadEvent event) {
        unavailableWorlds.remove(event.getWorld().getUID());
        if (!externalRecovery) {
            event.getWorld().getEntities().forEach(this::recoverStale);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (!externalRecovery) {
            event.getEntities().forEach(this::recoverStale);
        }
    }

    private void recoverStale(Entity entity) {
        EncounterRecovery.recover(entity, owns(entity));
    }

    private Anchor findAnchor(Entity entity) {
        if (entity == null || anchors.isEmpty()) {
            return null;
        }
        for (Anchor anchor : anchors) {
            if (entity.equals(anchor.crystal)) {
                return anchor;
            }
        }
        return null;
    }

    boolean owns(Entity entity) {
        if (dragon == null) {
            return false;
        }
        if (entity.equals(dragon) || defenders.contains(entity) || findAnchor(entity) != null) {
            return true;
        }
        return work != null && work.owns(entity) || attackWork != null && attackWork.owns(entity);
    }

    /** Registers a persistent encounter-owned entity for cleanup and restart discovery. */
    public void own(Entity entity, String kind) {
        requireWork().own(entity, kind);
    }

    /** Combat attribution survives parent death, but never crosses an attempt boundary. */
    public boolean ownsCombatant(Entity entity) {
        return entity != null && work != null && !work.isClosed() && combatOwners.containsKey(entity.getUniqueId());
    }

    /** Original objective identity; roaming, riding and parent death do not reassign it. */
    public UUID anchorId(Entity entity) {
        Anchor anchor = entity == null ? null : combatOwners.get(entity.getUniqueId());
        return anchor == null ? null : anchor.id;
    }

    /** Call in Paper's pre-spawn consumer, not a post-spawn listener. Mobs also gate their parent's Anchor. */
    public boolean inheritOwnership(Entity entity, Entity parent) {
        Anchor anchor = parent == null ? null : combatOwners.get(parent.getUniqueId());
        if (anchor == null || work == null || work.isClosed() || !anchors.contains(anchor)) {
            return false;
        }
        registerCombatant(entity, anchor);
        return true;
    }

    private void registerCombatant(Entity entity, Anchor anchor) {
        Anchor previous = combatOwners.get(entity.getUniqueId());
        if (previous != null && previous != anchor) {
            throw new IllegalArgumentException("Combatants cannot change their original Anchor");
        }
        waveWork.own(entity, entity instanceof Mob ? "defender" : "defender-effect");
        if (combatOwners.putIfAbsent(entity.getUniqueId(), anchor) == null && entity instanceof Mob mob) {
            defenders.add(mob);
            anchor.wave.add(mob);
            mob.setPersistent(true);
            setCombatRange(mob);
            anchor.crystal.setGlowing(false);
        }
    }

    private void setCombatRange(Mob mob) {
        var range = mob.getAttribute(Attribute.FOLLOW_RANGE);
        if (range != null) {
            // Native zombie randomization must not shrink pursuit below the whole arena diameter.
            range.getModifiers().stream().filter(modifier -> modifier.getAmount() < 0).forEach(range::removeModifier);
            range.setBaseValue(config.arenaRadius() * 2);
        }
    }

    /** Recoverable descendant spawn. Initialization and ownership run before public spawn callbacks. */
    public Mob spawnCombatant(Location location, EntityType type, Entity parent,
            java.util.function.Consumer<Mob> initialize) {
        Anchor anchor = parent == null ? null : combatOwners.get(parent.getUniqueId());
        if (anchor == null || !anchors.contains(anchor)) {
            throw new IllegalArgumentException("Parent is not an active Encounter combatant");
        }
        return spawnCombatant(location, type, anchor, initialize);
    }

    private Mob spawnCombatant(Location location, EntityType type, Anchor anchor,
            java.util.function.Consumer<Mob> initialize) {
        EncounterWork owner = waveWork;
        Entity entity = location.getWorld().spawnEntity(location, type,
                org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM, spawned -> {
                    if (!(spawned instanceof Mob mob)) {
                        throw new IllegalArgumentException("Defenders must be mobs");
                    }
                    registerCombatant(mob, anchor);
                    defenderInitializers.put(mob.getUniqueId(), initialize);
                    battles.preventDespawn(mob);
                    initialize.accept(mob);
                    setCombatRange(mob);
                });
        if (!entity.isValid() || entity.isDead() || waveWork != owner || owner.isClosed() || dragon == null) {
            entity.remove();
            throw new IllegalStateException("Defender spawn was refused");
        }
        unassigned.add((Mob) entity);
        return (Mob) entity;
    }

    /** All delayed warnings, damage and landing effects must use this attempt-scoped scheduler. */
    public Scheduler.Task runLater(Duration delay, Runnable effect) {
        return requireWork().later(delay, effect);
    }

    /** Repeating effects are cancelled on every termination, not just on plugin shutdown. */
    public Scheduler.Task runRepeating(Duration delay, Duration period, Runnable effect) {
        return requireWork().repeating(delay, period, effect);
    }

    /** Restore temporary effects/UI on termination or call the returned action on normal expiry. */
    public Runnable onCleanup(Runnable restore) {
        return requireWork().onCleanup(restore);
    }

    /** Register native phase ownership before changing flight/landing behavior via Paper. */
    public void ownDragonPhase() {
        requireWork();
        EnderDragon owned = dragon;
        if (owned.getPersistentDataContainer().has(EncounterRecovery.ORIGINAL_PHASE)) {
            return;
        }
        EnderDragon.Phase original = owned.getPhase();
        owned.getPersistentDataContainer().set(EncounterRecovery.ORIGINAL_PHASE, PersistentDataType.STRING,
                original.name());
        onCleanup(() -> {
            if (!owned.isDead() && !owned.getUniqueId().equals(completed)) {
                owned.setPhase(original);
            }
            owned.getPersistentDataContainer().remove(EncounterRecovery.ORIGINAL_PHASE);
        });
    }

    private EncounterWork requireWork() {
        if (work == null || closed) {
            throw new IllegalStateException("No active Encounter owns this effect");
        }
        return work;
    }

    private List<Location> snapshotOccupied() {
        List<Location> occupied = new ArrayList<>(anchors.size() + defenders.size());
        for (Anchor objective : anchors) {
            occupied.add(objective.home);
        }
        for (Mob mob : defenders) {
            if (mob.isValid() && !mob.isDead()) {
                occupied.add(mob.getLocation());
            }
        }
        return occupied;
    }

    private Location defenderSite(Anchor anchor) {
        List<Location> occupied = batchOccupied != null ? batchOccupied : snapshotOccupied();
        Location site = arena.defenderSite(anchor.home, anchor.spawnIndex++, anchor.spawnCount, occupied);
        if (batchOccupied != null) {
            batchOccupied.add(site);
        }
        return site;
    }

    private EnderCrystal spawnAnchor(Location ground) {
        EncounterWork owner = waveWork;
        EnderCrystal crystal = ground.getWorld().spawn(ground, EnderCrystal.class);
        if (!crystal.isValid() || waveWork != owner || owner.isClosed() || dragon == null) {
            crystal.remove();
            throw new IllegalStateException("Anchor spawn was refused");
        }
        owner.own(crystal, "anchor");
        return crystal;
    }

    /** Linear to the cap: 10 Wardens and 8 Withers at 20 players, never fewer than two of each. */
    private static int finalWardens(int population) {
        return population == 0 ? 0 : Math.max(2, (population + 1) / 2);
    }

    private static int finalWithers(int population) {
        return population == 0 ? 0 : Math.max(2, (2 * population + 4) / 5);
    }

    private record OpeningGroup(int unit, int kind) {
    }

    /** Opening group kinds: 0-2 mounted pairs, 3 tower, 4 single, 5 camel husk jockey, 6-7 spear/sword chicken jockey. */
    private static int openingGroupSize(int kind) {
        return switch (kind) {
            case 3, 5 -> 3;
            case 4 -> 1;
            default -> 2;
        };
    }

    /** Place towers, jockeys and intact pairs first, then balance with individual undead. */
    private List<List<OpeningGroup>> openingRoster(int population) {
        var roster = new ArrayList<List<OpeningGroup>>();
        int[] members = new int[openingGround.size()];
        for (int index = 0; index < members.length; index++) {
            roster.add(new ArrayList<>());
        }
        int towers = population / 2 + population % 2;
        for (int unit = 0; unit < towers; unit++) {
            int index = unit % members.length;
            roster.get(index).add(new OpeningGroup(unit, 3));
            members[index] += 3;
        }
        // Per player: four mounted groups (3 members for the camel husk jockey) and two chicken jockeys.
        for (int unit = 0; unit < population; unit++) {
            for (int kind : new int[] {0, 1, 2, 5, 6, 7}) {
                int index = 0;
                for (int candidate = 1; candidate < members.length; candidate++) {
                    if (members[candidate] < members[index]) {
                        index = candidate;
                    }
                }
                roster.get(index).add(new OpeningGroup(unit, kind));
                members[index] += openingGroupSize(kind);
            }
        }
        for (int member = 0; member < 9 * population - 3 * towers; member++) {
            int index = 0;
            for (int candidate = 1; candidate < members.length; candidate++) {
                if (members[candidate] < members[index]) {
                    index = candidate;
                }
            }
            roster.get(index).add(new OpeningGroup(member, 4));
            members[index]++;
        }
        // A shared cap spawns the queue front-first; mix the kinds so the first batch is not all towers.
        for (int index = 0; index < members.length; index++) {
            java.util.Collections.shuffle(roster.get(index), new java.util.Random(index));
        }
        return roster;
    }

    private void installAnchor(Location ground, List<OpeningGroup> openingGroups) {
        var objective = new Anchor(spawnAnchor(ground), ground);
        anchors.add(objective);
        if (waveNumber == 1) {
            for (var group : openingGroups) {
                queue(objective, openingGroupSize(group.kind()), () -> spawnOpeningGroup(objective, group));
            }
        } else if (waveNumber == 2) {
            queueSecondRoster(objective);
        } else {
            for (int unit = 0; unit < rosterUnits; unit++) {
                queueRosterUnit(objective, unit);
            }
        }
        // Slots cover exactly the first batch this Anchor's share of the cap allows, so it spawns as a full ring.
        int share = (config.maxDefenders() + openingGround.size() - 1) / openingGround.size();
        int used = 0;
        int slots = 0;
        for (var spawn : objective.pending) {
            if (used + spawn.size() > share) {
                break;
            }
            used += spawn.size();
            slots++;
        }
        objective.spawnCount = Math.max(1, slots);
        objective.waveInstalled = true;
    }

    private void queue(Anchor objective, int size, Runnable spawn) {
        objective.pending.add(new PendingSpawn(size, spawn));
    }

    private static boolean cleared(Anchor anchor) {
        return anchor.wave.isEmpty() && anchor.pending.isEmpty();
    }

    private int living() {
        int total = 0;
        for (Anchor anchor : anchors) {
            total += anchor.wave.size();
        }
        return total;
    }

    /** Releases queued defenders into free slots, then targets the new ones at once. */
    private void refill() {
        releaseQueued();
        highlightLastDefenders();
        targetUnassigned();
    }

    /** Waves one and two: once nothing is queued and at most ten defenders remain, all of them glow. */
    private void highlightLastDefenders() {
        if (waveNumber > 2 || anchors.isEmpty() || living() > LAST_DEFENDERS_GLOW) {
            return;
        }
        for (Anchor anchor : anchors) {
            if (!anchor.waveInstalled || !anchor.pending.isEmpty()) {
                return;
            }
        }
        for (Anchor anchor : anchors) {
            for (Mob defender : anchor.wave) {
                if (defender.isValid() && !defender.isGlowing()) {
                    defender.setGlowing(true);
                }
            }
        }
    }

    /**
     * One global cap of living defenders. Free slots go to whichever Anchor has the fewest living defenders and
     * still has a queue, so an Anchor that finishes early donates its share to the rest.
     */
    private void releaseQueued() {
        List<Location> previousBatch = batchOccupied;
        try {
            while (true) {
                Anchor next = null;
                for (Anchor anchor : anchors) {
                    if (!anchor.pending.isEmpty() && (next == null || anchor.wave.size() < next.wave.size())) {
                        next = anchor;
                    }
                }
                // Wait for room rather than skipping ahead, so a three-mob tower is never starved by single mobs.
                if (next == null || next.pending.peek().size() > config.maxDefenders() - living()) {
                    return;
                }
                if (batchOccupied == null) {
                    batchOccupied = snapshotOccupied();
                }
                next.pending.poll().spawn().run();
            }
        } finally {
            batchOccupied = previousBatch;
        }
    }

    /** One snapshot of the Combat Population: eligible players with their positions. */
    private record Combatant(Player player, double x, double y, double z) {
        double distanceSquared(Mob mob) {
            double dx = x - mob.getX();
            double dy = y - mob.getY();
            double dz = z - mob.getZ();
            return dx * dx + dy * dy + dz * dz;
        }
    }

    private List<Combatant> combatSnapshot() {
        var population = new ArrayList<Combatant>();
        for (Player player : dragon.getWorld().getPlayers()) {
            if (arena.participant(player)) {
                population.add(new Combatant(player, player.getX(), player.getY(), player.getZ()));
            }
        }
        return population;
    }

    private void pickTarget(Mob defender, List<Combatant> population) {
        Combatant nearest = null;
        double nearestDistanceSquared = Double.MAX_VALUE;
        for (Combatant candidate : population) {
            double distanceSquared = candidate.distanceSquared(defender);
            if (distanceSquared < nearestDistanceSquared) {
                nearestDistanceSquared = distanceSquared;
                nearest = candidate;
            }
        }
        if (nearest != null && defender.getTarget() instanceof Player current) {
            for (Combatant candidate : population) {
                if (candidate.player().equals(current)
                        && Math.sqrt(candidate.distanceSquared(defender)) <= Math.sqrt(nearestDistanceSquared)
                                + TARGET_HYSTERESIS) {
                    return;
                }
            }
        }
        battles.targetDefender(defender, nearest == null ? null : nearest.player());
    }

    /** Defenders spawned by a refill or replacement must not idle until their slice comes round. */
    private void targetUnassigned() {
        if (unassigned.isEmpty()) {
            return;
        }
        var population = combatSnapshot();
        unassigned.stream().filter(Mob::isValid).forEach(defender -> pickTarget(defender, population));
        unassigned.clear();
    }

    /**
     * One tick of the staggered pass. Each cycle snapshots the living defenders into a queue and works through it
     * in even slices, so a defender dying mid-cycle never makes another one lose its turn.
     */
    private void targetSlice() {
        if (dragon == null || arena == null) {
            return;
        }
        if (cycleQueue.isEmpty()) {
            for (Anchor anchor : anchors) {
                for (Mob defender : anchor.wave) {
                    if (defender.isValid()) {
                        cycleQueue.add(defender);
                    }
                }
            }
            sliceSize = (cycleQueue.size() + TARGET_CYCLE_TICKS - 1) / TARGET_CYCLE_TICKS;
        }
        if (cycleQueue.isEmpty()) {
            return;
        }
        var population = combatSnapshot();
        try {
            for (int i = 0; i < sliceSize && !cycleQueue.isEmpty(); i++) {
                var defender = cycleQueue.poll();
                if (defender.isValid()) {
                    pickTarget(defender, population);
                }
            }
        } catch (RuntimeException exception) {
            abort(exception);
        }
    }

    /** Witches spend their next attack on the neediest nearby fellow defender, like native raid support. */
    private void witchSupport() {
        var settings = config.witchSupport();
        if (!settings.enabled() || dragon == null || defenders.isEmpty()) {
            return;
        }
        long cooldown = Math.round(settings.cooldownSeconds() * 20);
        try {
            for (Mob defender : List.copyOf(defenders)) {
                if (!(defender instanceof org.bukkit.entity.Witch witch) || !witch.isValid()
                        || witch.isDrinkingPotion() || supportCooling(witch)) {
                    continue;
                }
                var choice = CrownWitches.choose(witch, defenders, settings, battles);
                if (choice.isPresent()) {
                    witchSupportUntil.put(witch.getUniqueId(), encounterTicks + cooldown);
                    CrownWitches.throwAt(witch, choice.get(), settings, battles);
                }
            }
        } catch (RuntimeException exception) {
            abort(exception);
        }
    }

    private boolean supportCooling(org.bukkit.entity.Witch witch) {
        return witchSupportUntil.getOrDefault(witch.getUniqueId(), Long.MIN_VALUE) > encounterTicks;
    }

    private void refillSoon() {
        if (!closed && dragon != null && !refillQueued) {
            refillQueued = true;
            scheduler.runLater(Duration.ZERO, () -> {
                refillQueued = false;
                if (closed || dragon == null) {
                    return;
                }
                try {
                    refill();
                } catch (RuntimeException exception) {
                    abort(exception);
                }
            });
        }
    }

    /** Final units count Wardens with fewer Withers. */
    private void queueRosterUnit(Anchor objective, int unit) {
        int anchorIndex = anchors.indexOf(objective);
        int anchorCount = openingGround.size();
        if (unit % anchorCount == anchorIndex) {
            queue(objective, 1, () -> spawnCombatant(defenderSite(objective), EntityType.WARDEN, objective,
                    battles::preventDespawn));
        }
        // Continue around the ring after the Wardens to balance both species and total counts.
        if (unit < finalWithers && (unit + rosterUnits) % anchorCount == anchorIndex) {
            // WitherListener's NORMAL spawn handler intentionally supplies its configured enhancements.
            queue(objective, 1, () -> spawnCombatant(defenderSite(objective), EntityType.WITHER, objective,
                    mob -> ((org.bukkit.entity.Wither) mob).setInvulnerableTicks(220)));
        }
    }

    private void queueSecondRoster(Anchor objective) {
        var species = new ArrayList<java.util.ArrayDeque<EntityType>>();
        int offset = 0;
        for (EntityType type : SECOND_ROSTER_TYPES) {
            int count = secondRosterCount(type);
            var mine = new java.util.ArrayDeque<EntityType>();
            for (int member = 0; member < count; member++) {
                if ((offset + member) % openingGround.size() == anchors.indexOf(objective)) {
                    mine.add(type);
                }
            }
            species.add(mine);
            // Each species occupies consecutive ring slots: both species and total counts differ by at most one.
            offset += count;
        }
        // Interleave species so a capped first batch still contains every kind.
        for (boolean added = true; added;) {
            added = false;
            for (var mine : species) {
                EntityType type = mine.poll();
                if (type != null) {
                    queue(objective, 1, () -> spawnSecondMember(objective, type));
                    added = true;
                }
            }
        }
    }

    private void spawnSecondMember(Anchor objective, EntityType species) {
        spawnCombatant(defenderSite(objective), species, objective, defender -> {
            battles.preventDespawn(defender);
            var damage = defender.getAttribute(Attribute.ATTACK_DAMAGE);
            if (damage != null) {
                damage.setBaseValue(config.defenderDamage());
            }
            if (defender instanceof org.bukkit.entity.PiglinBrute brute) {
                brute.setImmuneToZombification(true);
            }
            if (defender instanceof org.bukkit.entity.Guardian || defender instanceof org.bukkit.entity.Blaze
                    || defender instanceof org.bukkit.entity.Evoker) {
                battles.prepareRangedDefender(defender);
            }
        });
    }

    private int secondRosterCount(EntityType species) {
        return switch (species) {
            case RAVAGER -> (7 * rosterUnits + 9) / 10;
            case GUARDIAN, VINDICATOR -> (3 * rosterUnits + 1) / 2;
            case PIGLIN_BRUTE -> 2 * rosterUnits;
            default -> rosterUnits;
        };
    }

    private void spawnOpeningGroup(Anchor objective, OpeningGroup group) {
        Location site = defenderSite(objective);
        switch (group.kind()) {
            case 0 -> spawnOpeningPair(objective, site, EntityType.ZOMBIE_HORSE,
                    EntityType.ZOMBIE, false, org.bukkit.Material.IRON_SPEAR);
            case 1 -> spawnOpeningPair(objective, site, EntityType.SPIDER, EntityType.SKELETON, false,
                    org.bukkit.Material.BOW);
            case 2 -> spawnOpeningPair(objective, site, EntityType.CAVE_SPIDER,
                    EntityType.BOGGED, false, org.bukkit.Material.BOW);
            case 3 -> {
                int variation = group.unit();
                var types = OPENING_SINGLES;
                var crowns = List.of(EntityType.SKELETON, EntityType.STRAY, EntityType.BOGGED, EntityType.PARCHED);
                Mob previous = null;
                for (int member = 0; member < 3; member++) {
                    // Native passengers control the stack; a melee crown cannot reach players several mobs below.
                    EntityType type = member == 2 ? crowns.get(variation % crowns.size())
                            : types.get((variation + member) % types.size());
                    Mob next = spawnCombatant(site, type, objective,
                            openingInitializer(type));
                    if (previous != null && !previous.addPassenger(next)) {
                        throw new IllegalStateException("Opening tower attachment was refused");
                    }
                    previous = next;
                }
            }
            case 4 -> {
                EntityType type = OPENING_SINGLES.get(group.unit() % OPENING_SINGLES.size());
                spawnCombatant(site, type, objective, openingInitializer(type));
            }
            case 5 -> {
                // Native jockey: the front Husk steers the Camel Husk, the Parched shoots from behind.
                Mob camel = spawnCombatant(site, EntityType.CAMEL_HUSK, objective,
                        openingInitializer(EntityType.CAMEL_HUSK).andThen(mob -> mob.getEquipment().setItem(
                                org.bukkit.inventory.EquipmentSlot.SADDLE,
                                new org.bukkit.inventory.ItemStack(org.bukkit.Material.SADDLE))));
                Mob husk = spawnCombatant(site, EntityType.HUSK, camel, openingInitializer(EntityType.HUSK).andThen(
                        mob -> mob.getEquipment().setItemInMainHand(
                                new org.bukkit.inventory.ItemStack(org.bukkit.Material.IRON_SPEAR))));
                Mob parched = spawnCombatant(site, EntityType.PARCHED, camel, openingInitializer(EntityType.PARCHED));
                if (!camel.addPassenger(husk) || !camel.addPassenger(parched)) {
                    throw new IllegalStateException("Opening camel husk jockey attachment was refused");
                }
            }
            case 6 -> spawnOpeningPair(objective, site, EntityType.CHICKEN, EntityType.ZOMBIE, true,
                    org.bukkit.Material.IRON_SPEAR);
            case 7 -> spawnOpeningPair(objective, site, EntityType.CHICKEN, EntityType.ZOMBIE, true,
                    org.bukkit.Material.IRON_SWORD);
            default -> throw new IllegalArgumentException("Unknown opening group " + group.kind());
        }
    }

    private void spawnOpeningPair(Anchor objective, Location site, EntityType mountType, EntityType riderType,
            boolean baby, org.bukkit.Material weapon) {
        Mob mount = spawnCombatant(site, mountType, objective, openingInitializer(mountType));
        var initialize = openingInitializer(riderType);
        Mob rider = spawnCombatant(site, riderType, mount, mob -> {
            initialize.accept(mob);
            if (baby && mob instanceof org.bukkit.entity.Zombie zombie) {
                zombie.setBaby();
            }
            mob.getEquipment().setItemInMainHand(new org.bukkit.inventory.ItemStack(weapon));
        });
        if (!mount.addPassenger(rider)) {
            throw new IllegalStateException("Opening rider attachment was refused");
        }
    }

    private java.util.function.Consumer<Mob> openingInitializer(EntityType type) {
        boolean armored = type != EntityType.ZOMBIE_HORSE && type != EntityType.SPIDER
                && type != EntityType.CAVE_SPIDER && type != EntityType.CHICKEN && type != EntityType.CAMEL_HUSK;
        int ordinal = armored ? openingArmorIndex++ : -1;
        return mob -> {
            initializeOpeningMob(mob);
            // ponytail: evenly distributed armor, captured once so recovery cannot reroll equipment or add lives.
            if (ordinal >= 0 && ordinal * config.openingArmorPercentage() % 100 < config.openingArmorPercentage()) {
                String tier = ordinal % 10 == 0 ? "IRON" : ordinal % 2 == 0 ? "LEATHER" : "CHAINMAIL";
                mob.getEquipment().setHelmet(new org.bukkit.inventory.ItemStack(
                        org.bukkit.Material.valueOf(tier + "_HELMET")));
                if (ordinal % 2 == 0) {
                    mob.getEquipment().setChestplate(new org.bukkit.inventory.ItemStack(
                            org.bukkit.Material.valueOf(tier + "_CHESTPLATE")));
                }
            }
        };
    }

    private void initializeOpeningMob(Mob mob) {
        battles.preventDespawn(mob);
        battles.disableEquipmentPickup(mob);
        var attack = mob.getAttribute(Attribute.ATTACK_DAMAGE);
        if (attack != null) {
            attack.setBaseValue(config.defenderDamage());
        }
        var reinforcements = mob.getAttribute(Attribute.SPAWN_REINFORCEMENTS);
        if (reinforcements != null) {
            reinforcements.setBaseValue(0);
        }
        mob.getEquipment().clear();
        if (mob instanceof org.bukkit.entity.Zombie zombie) {
            zombie.setAdult();
        }
        if (mob instanceof org.bukkit.entity.AbstractSkeleton skeleton) {
            mob.getEquipment().setItemInMainHand(new org.bukkit.inventory.ItemStack(
                    skeleton instanceof org.bukkit.entity.WitherSkeleton ? org.bukkit.Material.STONE_SWORD
                            : org.bukkit.Material.BOW));
        }
    }

    private void maintainDefenders() {
        for (Anchor anchor : anchors) {
            Location home = anchor.home;
            var invalid = anchor.wave.stream().filter(mob -> !mob.isValid()).toList();
            if (anchor.crystal.isValid() && invalid.isEmpty()) {
                anchor.recoveryPasses = 0; // Only consecutive failed passes exhaust recovery.
            } else if (++anchor.recoveryPasses > 3) {
                throw new IllegalStateException("Anchor recovery exhausted after three consecutive replacement passes"
                        + "; crystal valid=" + anchor.crystal.isValid() + ", invalid defenders: "
                        + invalid.stream().map(this::describe).toList());
            }
            if (!anchor.crystal.isValid()) {
                waveWork.forget(anchor.crystal);
                anchor.crystal.remove();
                anchor.crystal = spawnAnchor(home);
                anchor.crystal.setGlowing(cleared(anchor));
            }
            for (int i = 0; i < anchor.wave.size(); i++) {
                Mob defender = anchor.wave.get(i);
                if (!defender.isValid()) {
                    server.getLogger().info("[Shattered Crown] Replacing invalid defender " + describe(defender));
                    removalCauses.remove(defender.getUniqueId());
                    var initialize = defenderInitializers.remove(defender.getUniqueId());
                    defenders.remove(defender);
                    combatOwners.remove(defender.getUniqueId());
                    waveWork.forget(defender);
                    anchor.wave.remove(i--);
                    defender.remove();
                    spawnCombatant(defenderSite(anchor), defender.getType(), anchor,
                            initialize == null ? battles::preventDespawn : initialize);
                    continue;
                }
                Location location = defender.getLocation();
                if (!location.getWorld().equals(home.getWorld()) || !arena.contains(location)
                        || arena.protectedArrival(location)) {
                    defender.teleport(defenderSite(anchor));
                }
            }
        }
        refill();
    }

    private String describe(Mob mob) {
        Location at = mob.getLocation();
        return mob.getType() + " at " + at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ()
                + " dead=" + mob.isDead() + " chunkLoaded="
                + mob.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                + " removal=" + removalCauses.get(mob.getUniqueId());
    }

    /** Remembers why an owned defender vanished without dying, and prunes removed owned projectiles. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDefenderRemoved(org.bukkit.event.entity.EntityRemoveEvent event) {
        if (combatOwners.isEmpty()) {
            return;
        }
        Entity entity = event.getEntity();
        UUID id = entity.getUniqueId();
        if (entity instanceof Mob && combatOwners.containsKey(id)
                && event.getCause() != org.bukkit.event.entity.EntityRemoveEvent.Cause.DEATH) {
            removalCauses.put(id, event.getCause());
        } else if (entity instanceof Projectile && combatOwners.remove(id) != null) {
            if (waveWork != null && !waveWork.isClosed()) {
                waveWork.forget(entity);
            }
            groundedArrows.remove(id);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTarget(org.bukkit.event.entity.EntityTargetLivingEntityEvent event) {
        if (ownsCombatant(event.getEntity()) && event.getTarget() != null
                && (!(event.getTarget() instanceof Player player) || !isParticipant(player))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onWardenAnger(io.papermc.paper.event.entity.WardenAngerChangeEvent event) {
        if (ownsCombatant(event.getEntity())
                && (!(event.getTarget() instanceof Player player) || !isParticipant(player))) {
            event.setCancelled(true);
        }
    }

    /** Shared target boundary for encounter attacks and future warnings. */
    public boolean isParticipant(Player player) {
        return arena != null && arena.participant(player);
    }

    /** Shared protection boundary, including arrivals outside the combat arena. */
    public boolean isProtectedArrival(Location location) {
        if (arena != null) {
            return arena.protectedArrival(location);
        }
        World world = location.getWorld();
        if (!isManagedWorld(world)) {
            return false;
        }
        var battle = battles.battle(world);
        return battle != null && battle.getEnderDragon() != null
                && new EncounterArena(battle.getEnderDragon().getPodium(), nextConfig).protectedArrival(location);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        Entity rawTarget = event.getEntity();
        if (dragon == null && combatOwners.isEmpty() && anchors.isEmpty()
                && (!isManagedWorld(rawTarget.getWorld())
                        || !(rawTarget instanceof Player || rawTarget instanceof EnderDragon
                                || rawTarget instanceof ComplexEntityPart))) {
            return;
        }
        Entity target = rawTarget instanceof ComplexEntityPart part ? part.getParent() : rawTarget;
        Entity direct = event instanceof EntityDamageByEntityEvent byEntity ? byEntity.getDamager()
                : event.getDamageSource().getDirectEntity();
        Entity source = event.getDamageSource().getCausingEntity();
        if (source == null) {
            source = direct;
        }
        if (source instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            source = shooter;
        } else if (source instanceof TNTPrimed tnt && tnt.getSource() != null) {
            source = tnt.getSource();
        } else if (source instanceof org.bukkit.entity.AreaEffectCloud cloud
                && cloud.getSource() instanceof Entity owner) {
            source = owner;
        }
        source = source instanceof ComplexEntityPart part ? part.getParent() : source;
        direct = direct instanceof ComplexEntityPart part ? part.getParent() : direct;
        if ((ownsCombatant(source) || ownsCombatant(direct)) && combatAlly(target)) {
            event.setCancelled(true);
            return;
        }
        if (target instanceof Player player
                && (source != null && encounterEnemy(source) || direct != null && encounterEnemy(direct))
                && (isProtectedArrival(player.getLocation()) || dragon != null && !isParticipant(player)
                        || openingGrace() && (dragon.equals(source) || dragon.equals(direct)))) {
            event.setCancelled(true);
            return;
        }
        if (dragon == null && target instanceof EnderDragon candidate && isManagedDragon(candidate)) {
            if (protectedSource(source) || protectedSource(direct)
                    || protectedSource(event.getDamageSource().getDirectEntity())) {
                event.setCancelled(true);
                return;
            }
            if (retryDelay == 0) {
                pulse();
            }
        }
        if (dragon == null) {
            return;
        }
        Anchor objective = findAnchor(target);
        boolean enemy = target.equals(dragon) || objective != null || ownsCombatant(target);
        if (enemy && (protectedSource(source) || protectedSource(direct)
                || protectedSource(event.getDamageSource().getDirectEntity()))) {
            event.setCancelled(true);
            return;
        }
        if (target.equals(dragon) && shielded()) {
            event.setCancelled(true);
        } else if (target.equals(dragon)) {
            if (!Double.isFinite(event.getFinalDamage()) || event.getFinalDamage() < 0) {
                event.setCancelled(true);
                return;
            }
            if (explosive(event)) {
                double spent = java.util.Arrays.stream(explosionBuckets).sum()
                        + explosionReservations.values().stream().mapToDouble(Double::doubleValue).sum();
                capDamage(event, config.explosionWindowBudget() - spent);
            }
            if (!event.isCancelled() && waveNumber < 3) {
                double pending = damageReservations.values().stream().mapToDouble(Double::doubleValue).sum();
                capDamage(event, Math.max(0,
                        dragon.getHealth() - attemptMaxHealth * nextGateFraction() - pending));
            }
            if (!event.isCancelled()) {
                damageReservations.put(event, event.getFinalDamage());
            }
            if (!event.isCancelled() && explosive(event)) {
                explosionReservations.put(event, event.getFinalDamage());
            }
        }
        if (objective != null) {
            event.setCancelled(true); // Remove the objective without a terrain-damaging crystal explosion.
            if (objective.waveInstalled && cleared(objective) && source instanceof Player player
                    && isParticipant(player) && !explosive(event) && !installingWave) {
                objective.crystal.remove();
                anchors.remove(objective);
                if (anchors.isEmpty()) {
                    clearedWaves = waveNumber;
                    if (!config.movementAttacks()) {
                        resetAttacks();
                    }
                    startHunt();
                }
            }
        }
    }

    private boolean isManagedDragon(EnderDragon candidate) {
        World world = candidate.getWorld();
        if (!isManagedWorld(world) || unavailableWorlds.contains(world.getUID())) {
            return false;
        }
        var battle = battles.battle(world);
        return battle != null && candidate.equals(battle.getEnderDragon());
    }

    private boolean protectedSource(Entity entity) {
        if (entity == null) {
            return false;
        }
        Entity attribution = null;
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            attribution = shooter;
        } else if (entity instanceof TNTPrimed tnt) {
            attribution = tnt.getSource();
        } else if (entity instanceof org.bukkit.entity.AreaEffectCloud cloud
                && cloud.getSource() instanceof Entity owner) {
            attribution = owner;
        }
        return isProtectedArrival(entity.getLocation()) || entity.getPersistentDataContainer().has(PROTECTED_SHOT)
                || attribution != null && (isProtectedArrival(attribution.getLocation())
                        || attribution.getPersistentDataContainer().has(PROTECTED_SHOT));
    }

    private boolean encounterEnemy(Entity entity) {
        Entity target = entity instanceof ComplexEntityPart part ? part.getParent() : entity;
        return target.equals(dragon) || target instanceof EnderDragon candidate && isManagedDragon(candidate)
                || ownsCombatant(target) || findAnchor(target) != null;
    }

    private boolean combatAlly(Entity entity) {
        Entity target = entity instanceof ComplexEntityPart part ? part.getParent() : entity;
        return target instanceof org.bukkit.entity.Enderman || ownsCombatant(target) || target.equals(dragon);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLingering(org.bukkit.event.entity.LingeringPotionSplashEvent event) {
        if (protectedSource(event.getEntity())) {
            event.getAreaEffectCloud().getPersistentDataContainer().set(PROTECTED_SHOT, PersistentDataType.BYTE,
                    (byte) 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPotion(org.bukkit.event.entity.PotionSplashEvent event) {
        if (CrownWitches.isSupport(event.getEntity())) {
            // Support splashes only ever help fellow defenders.
            event.getAffectedEntities().stream()
                    .filter(entity -> !(entity instanceof Mob && ownsCombatant(entity)) || entity.equals(dragon)
                            || CrownWitches.harmedBy(event.getEntity(), entity))
                    .forEach(entity -> event.setIntensity(entity, 0));
            return;
        }
        if (ownsCombatant(event.getEntity())
                || event.getEntity().getShooter() instanceof Entity source && ownsCombatant(source)) {
            event.getAffectedEntities().stream().filter(this::combatAlly)
                    .forEach(entity -> event.setIntensity(entity, 0));
        }
        if (protectedSource(event.getEntity())) {
            event.getAffectedEntities().stream().filter(this::encounterEnemy)
                    .forEach(entity -> event.setIntensity(entity, 0));
        }
        Entity source = event.getEntity().getShooter() instanceof Entity owner ? owner : null;
        if (ownsCombatant(event.getEntity()) || source != null && encounterEnemy(source)) {
            event.getAffectedEntities().stream().filter(entity -> entity instanceof Player player
                    && (isProtectedArrival(player.getLocation()) || dragon != null && !isParticipant(player)
                            || openingGrace() && dragon.equals(source)))
                    .forEach(entity -> event.setIntensity(entity, 0));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCloud(org.bukkit.event.entity.AreaEffectCloudApplyEvent event) {
        if (ownsCombatant(event.getEntity())
                || event.getEntity().getSource() instanceof Entity source && ownsCombatant(source)) {
            event.getAffectedEntities().removeIf(this::combatAlly);
        }
        if (protectedSource(event.getEntity())) {
            event.getAffectedEntities().removeIf(this::encounterEnemy);
        }
        Entity source = event.getEntity().getSource() instanceof Entity owner ? owner : null;
        if (ownsCombatant(event.getEntity()) || source != null && encounterEnemy(source)) {
            event.getAffectedEntities().removeIf(entity -> entity instanceof Player player
                    && (isProtectedArrival(player.getLocation()) || dragon != null && !isParticipant(player)
                            || openingGrace() && dragon.equals(source)));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        Projectile projectile = event.getEntity();
        if (openingGrace() && dragon.equals(projectile.getShooter())) {
            event.setCancelled(true);
            return;
        }
        if (isProtectedArrival(projectile.getLocation())
                || projectile.getShooter() instanceof Entity shooter && protectedSource(shooter)) {
            projectile.getPersistentDataContainer().set(PROTECTED_SHOT, PersistentDataType.BYTE, (byte) 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onWitchAttack(ProjectileLaunchEvent event) {
        // A support throw stands in for the Witch's next attack, as it does for native raid Witches.
        if (event.getEntity() instanceof org.bukkit.entity.ThrownPotion potion && !CrownWitches.isSupport(potion)
                && potion.getShooter() instanceof org.bukkit.entity.Witch witch && ownsCombatant(witch)
                && supportCooling(witch)) {
            event.setCancelled(true);
            if (combatOwners.remove(potion.getUniqueId()) != null && waveWork != null && !waveWork.isClosed()) {
                waveWork.forget(potion);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCombatLaunch(ProjectileLaunchEvent event) {
        if (!combatOwners.isEmpty() && event.getEntity().getShooter() instanceof Entity source) {
            inheritOwnership(event.getEntity(), source);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpeningArrowHit(org.bukkit.event.entity.ProjectileHitEvent event) {
        if (waveNumber != 1 || event.getHitBlock() == null
                || !(event.getEntity() instanceof org.bukkit.entity.AbstractArrow arrow) || !ownsCombatant(arrow)) {
            return;
        }
        if (!groundedArrows.add(arrow.getUniqueId())) {
            return; // Repeated collisions must neither add tasks nor restart the three-second lifetime.
        }
        EncounterWork owner = waveWork;
        owner.later(Duration.ofSeconds(3), () -> {
            arrow.remove();
            owner.forget(arrow);
            combatOwners.remove(arrow.getUniqueId());
            groundedArrows.remove(arrow.getUniqueId());
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCombatLingering(org.bukkit.event.entity.LingeringPotionSplashEvent event) {
        inheritOwnership(event.getAreaEffectCloud(), event.getEntity());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCombatSpawn(EntitySpawnEvent event) {
        if (combatOwners.isEmpty()) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Entity source) {
            inheritOwnership(entity, source);
        } else if (entity instanceof TNTPrimed tnt && tnt.getSource() != null) {
            inheritOwnership(entity, tnt.getSource());
        } else if (entity instanceof org.bukkit.entity.AreaEffectCloud cloud
                && cloud.getSource() instanceof Entity source) {
            inheritOwnership(entity, source);
        } else if (entity instanceof org.bukkit.entity.Vex vex && vex.getOwner() != null) {
            inheritOwnership(entity, vex.getOwner());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent event) {
        if ((event.getEntity() instanceof TNTPrimed || event.getEntity() instanceof org.bukkit.entity.AreaEffectCloud)
                && protectedSource(event.getEntity())) {
            event.getEntity().getPersistentDataContainer().set(PROTECTED_SHOT, PersistentDataType.BYTE, (byte) 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHealing(EntityRegainHealthEvent event) {
        if (event.getEntity().equals(dragon)
                && event.getRegainReason() == EntityRegainHealthEvent.RegainReason.ENDER_CRYSTAL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (findAnchor(event.getIgnitingEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (!defenders.isEmpty() && defenders.contains(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (dragon == null || event.deathMessage() == null) {
            return;
        }
        Entity source = deathSource(event.getDamageSource().getCausingEntity());
        Entity direct = deathSource(event.getDamageSource().getDirectEntity());
        String cause;
        if (dragon.equals(source) || dragon.equals(direct)) {
            cause = "dragon";
            if (attackDamage != null && attackDamage.player().equals(event.getPlayer())
                    && attackDamage.source().equals(dragon)
                    && dragon.equals(event.getDamageSource().getDirectEntity())
                    && event.getDamageSource().getDamageType() == org.bukkit.damage.DamageType.DRAGON_BREATH) {
                cause = attackDamage.attack().name().toLowerCase(java.util.Locale.ROOT);
            }
        } else if (ownsCombatant(source) || ownsCombatant(direct)
                || ownsCombatant(event.getDamageSource().getDirectEntity())) {
            cause = "minion";
        } else {
            return;
        }
        // Keep Paper's broadcast, cancellation and showDeathMessages gamerule; use the server language.
        String key = "shattered-crown.death." + cause;
        Object[] placeholders = {"player", Component.text(event.getPlayer().getName())};
        event.deathMessage(messages.render(key, placeholders));
    }

    private static Entity deathSource(Entity entity) {
        if (entity instanceof ComplexEntityPart part) {
            return part.getParent();
        }
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            return shooter;
        }
        if (entity instanceof TNTPrimed tnt && tnt.getSource() != null) {
            return tnt.getSource();
        }
        if (entity instanceof org.bukkit.entity.AreaEffectCloud cloud && cloud.getSource() instanceof Entity owner) {
            return owner;
        }
        return entity;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof Player player) {
            cancelMark(player);
            clearDefenderTargets(player);
            updateAbsence(player, false);
        }
        if (defenders.remove(event.getEntity())) {
            defenderInitializers.remove(event.getEntity().getUniqueId());
            for (Anchor anchor : anchors) {
                if (anchor.wave.remove(event.getEntity()) && anchor.waveInstalled && cleared(anchor)) {
                    anchor.crystal.setGlowing(true);
                }
            }
            refillSoon();
        }
        if (event.getEntity().equals(dragon)) {
            completed = dragon.getUniqueId();
            cleanup(false);
        }
    }

    /** Defenders and their mounts drop no items or equipment; vanilla experience is kept. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDefenderDrops(EntityDeathEvent event) {
        if (!combatOwners.isEmpty() && !event.getDrops().isEmpty()
                && combatOwners.containsKey(event.getEntity().getUniqueId())) {
            event.getDrops().clear();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrematureDeath(EntityDeathEvent event) {
        if (event.getEntity().equals(dragon) && (clearedWaves < 3 || shielded())) {
            event.setCancelled(true);
            double floor = shielded() ? (waveNumber == 1 ? 1 : waveNumber == 2 ? 0.65 : 0.30) : nextGateFraction();
            event.setReviveHealth(attemptMaxHealth * floor);
            if (anchors.isEmpty()) {
                enterFinalGate();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        World fromWorld = event.getFrom().getWorld();
        World toWorld = event.getTo().getWorld();
        if (!fromWorld.equals(toWorld)) {
            recordEntry(toWorld);
        }
        if (dragon == null && entryDiscovery == null && hasCandidateDragon(toWorld)) {
            var mode = event.getPlayer().getGameMode();
            if (mode == org.bukkit.GameMode.SURVIVAL || mode == org.bukkit.GameMode.ADVENTURE) {
                discoverSoon();
            }
        }
        if (arena != null) {
            Player player = event.getPlayer();
            boolean toParticipant = arena.participantAt(player, event.getTo(), player.getGameMode());
            if (!toParticipant) {
                if (!marks.isEmpty()) {
                    cancelMark(player);
                }
                if (!defenders.isEmpty() && arena.participantAt(player, event.getFrom(), player.getGameMode())) {
                    clearDefenderTargets(player);
                }
            }
            if (toParticipant || fromWorld.equals(dragon.getWorld()) || toWorld.equals(dragon.getWorld())) {
                updateAbsence(player, toParticipant);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        onMove(event);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        cancelMark(event.getPlayer());
        clearDefenderTargets(event.getPlayer());
        updateAbsence(event.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
        World world = event.getPlayer().getWorld();
        recordEntry(world);
        if (dragon == null && entryDiscovery == null && isManagedWorld(world)) {
            discoverSoon();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        if (dragon == null && entryDiscovery == null && isManagedWorld(player.getWorld())) {
            discoverSoon();
        }
        if (arena != null) {
            boolean participates = arena.participantAt(player, player.getLocation(), event.getNewGameMode());
            if (!participates) {
                cancelMark(player);
                clearDefenderTargets(player);
            }
            updateAbsence(player, participates);
        }
    }

    private void cancelMark(Player player) {
        var mark = marks.remove(player.getUniqueId());
        if (mark != null) {
            mark.remove();
            if (player.isOnline()) {
                player.sendActionBar(Component.empty());
            }
            if (marks.isEmpty() && mainAttack == DebugAttack.PREY && mainWork != null) {
                mainWork.close();
            }
        }
    }

    private static String preyTimerLabel(double remaining) {
        return String.format(java.util.Locale.ROOT, "%.1fs", Math.max(0, remaining));
    }

    private void clearDefenderTargets(Player player) {
        if (defenders.isEmpty()) {
            return;
        }
        for (Mob mob : List.copyOf(defenders)) {
            if (!mob.isValid()) {
                continue;
            }
            battles.forgetDefenderTarget(mob, player);
            if (mob instanceof org.bukkit.entity.Wither wither) {
                for (var head : org.bukkit.entity.Wither.Head.values()) {
                    if (player.equals(wither.getTarget(head))) {
                        wither.setTarget(head, null);
                    }
                }
            }
        }
    }

    private void updateAbsence(Player changed, boolean participates) {
        if (dragon == null) {
            return;
        }
        boolean occupied = participates;
        if (!occupied) {
            for (Player player : dragon.getWorld().getPlayers()) {
                if (!player.equals(changed) && arena.participant(player)) {
                    occupied = true;
                    break;
                }
            }
        }
        if (occupied) {
            if (absence != null) {
                absence.cancel();
                absence = null;
            }
        } else if (absence == null) {
            absence = clockWork.later(Duration.ofSeconds(60), () -> {
                if (dragon != null && dragon.getWorld().getPlayers().stream().noneMatch(arena::participant)) {
                    cleanup(true);
                }
            });
        }
    }

    private void cleanup(boolean reset) {
        graceTicks = 0;
        if (clockWork != null) {
            clockWork.close();
            clockWork = null;
        }
        if (entryDiscovery != null) {
            entryDiscovery.cancel();
            entryDiscovery = null;
        }
        if (attackWork != null) {
            attackWork.close();
            attackWork = null;
        }
        hunting = false;
        endLanding();
        lanes.clear();
        marks.clear();
        areas.clear();
        pools.clear();
        poolCooldowns.clear();
        encounterTicks = 0;
        debugAttack = null;
        debugTarget = null;
        manualMode = false;
        rotation = null;
        rotationLoop = null;
        nextLanding = 0;
        landingNeedsRangedTurn = false;
        stopBombardments();
        if (work != null) {
            work.close();
            work = null;
        }
        if (absence != null) {
            absence.cancel();
            absence = null;
        }
        defenders.clear();
        witchSupportUntil.clear();
        unassigned.clear();
        cycleQueue.clear();
        removalCauses.clear();
        combatOwners.clear();
        defenderInitializers.clear();
        anchors.clear();
        openingGround.clear();
        finalEntered = false;
        waveNumber = 0;
        clearedWaves = 0;
        wavePopulation = 0;
        rosterUnits = 0;
        installingWave = false;
        waveWork = null;
        finalAcceptance = null;
        explosionBuckets = null;
        explosionCursor = 0;
        explosionReservations.clear();
        // Abort may run inside a later damage listener, before native damage applies.
        damageReservations.keySet().forEach(event -> event.setCancelled(true));
        damageReservations.clear();
        if (dragon != null && !dragon.getUniqueId().equals(completed) && !dragon.isDead()) {
            double fraction = dragon.getHealth() / dragon.getAttribute(Attribute.MAX_HEALTH).getValue();
            dragon.getAttribute(Attribute.MAX_HEALTH).setBaseValue(originalMaxHealth);
            dragon.setHealth(reset ? dragon.getAttribute(Attribute.MAX_HEALTH).getValue()
                    : Math.max(1, dragon.getAttribute(Attribute.MAX_HEALTH).getValue() * fraction));
        }
        if (dragon != null) {
            dragon.getPersistentDataContainer().remove(ORIGINAL_HEALTH);
        }
        dragon = null;
        arena = null;
        attemptMaxHealth = 0;
        populationWorld = null;
        entryPopulation = 0;
        playersOverride = null;
    }

    @Override
    public void close() {
        closed = true;
        if (discovery != null) {
            discovery.cancel();
        }
        cleanup(false);
        HandlerList.unregisterAll(this);
    }
}
