package de.kreiscraft.modules.shatteredcrown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.kreiscraft.core.command.CommandRegistrar;
import de.kreiscraft.core.event.EventBus;
import de.kreiscraft.core.message.ConfigurateMessageService;
import de.kreiscraft.core.module.ModuleContext;
import de.kreiscraft.core.service.ServiceRegistry;
import de.kreiscraft.testsupport.MockScheduler;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;
import org.spongepowered.configurate.BasicConfigurationNode;

/** Approved encounter/public-event seam. Native movement/attacks are checked by SecondWaveProbe. */
class SecondWaveEncounterTest {
    @org.junit.jupiter.api.extension.RegisterExtension
    static final org.junit.jupiter.api.extension.TestExecutionExceptionHandler NO_SILENT_SKIPS = (context, error) -> {
        if (error instanceof org.opentest4j.TestAbortedException) {
            throw new AssertionError("Unsupported MockBukkit behavior belongs at the Paper boundary", error);
        }
        throw error;
    };
    /** One scaling player: ceil rounding of the 10.2-per-player species ratios. */
    private static final Map<EntityType, Long> UNIT = Map.of(EntityType.RAVAGER, 1L, EntityType.GUARDIAN, 2L,
            EntityType.PIGLIN_BRUTE, 2L, EntityType.VINDICATOR, 2L, EntityType.BLAZE, 1L, EntityType.BREEZE, 1L,
            EntityType.EVOKER, 1L, EntityType.WITCH, 1L, EntityType.SILVERFISH, 1L);
    @TempDir
    Path data;
    private ServerMock server;
    private WorldMock end;
    private EnderDragon dragon;
    private PlayerMock player;
    private MockScheduler scheduler;
    private EncounterController encounter;
    private DragonBattleAccess battles;
    private ModuleContext context;

    @BeforeEach
    void start() throws Exception {
        server = MockBukkit.mock();
        var plugin = MockBukkit.createMockPlugin();
        end = server.addSimpleWorld("arena");
        end.setEnvironment(World.Environment.THE_END);
        for (int x = -40; x <= 40; x++) {
            for (int z = -40; z <= 40; z++) {
                end.getBlockAt(x, 63, z).setType(Material.END_STONE);
            }
        }
        dragon = end.spawn(new Location(end, 0, 80, 0), EnderDragon.class);
        dragon.setPodium(new Location(end, 0, 64, 0));
        player = server.addPlayer();
        player.teleport(new Location(end, 10, 64, 0));
        scheduler = new MockScheduler();
        var config = BasicConfigurationNode.root();
        config.node("world-key").set(end.getKey().toString());
        battles = new DragonBattleAccess() {
            @Override
            public org.bukkit.boss.DragonBattle battle(World world) {
                return world == end ? dragon.getDragonBattle() : null;
            }

            @Override
            public de.kreiscraft.platform.DragonFlightControl controlFlight(EnderDragon source, Runnable tick) {
                return new SimulatedDragonFlight(source, scheduler, tick);
            }

            @Override
            public void preventDespawn(Mob mob) {
                // MockBukkit omits these native attribute registrations and despawn setter.
                mob.registerAttribute(Attribute.ATTACK_DAMAGE);
                mob.registerAttribute(Attribute.SPAWN_REINFORCEMENTS);
            }

            @Override
            public void disableEquipmentPickup(Mob defender) {
                // Unsupported MockBukkit setter; OpeningRosterProbe asserts the real Paper equipment policy.
            }

            @Override
            public void prepareRangedDefender(Mob defender) {
                // MockBukkit has no native navigation/goals; SecondWaveProbe checks dry pursuit and native beam.
            }

            @Override
            public void targetDefender(Mob defender, org.bukkit.entity.Player target) {
                // MockBukkit has no Brute/Breeze Brain; native arrival transitions are exercised by SecondWaveProbe.
                defender.setTarget(target);
            }

            @Override
            public boolean hasLineOfSight(Mob viewer, Entity target) {
                return true; // MockBukkit has no ray tracing; SecondWaveProbe sees the native check.
            }

            @Override
            public void launchSplashPotion(Mob thrower, org.bukkit.util.Vector velocity,
                    java.util.function.Consumer<org.bukkit.entity.ThrownPotion> setup) {
                // MockBukkit has no projectile launch; spawn the same tagged potion at the thrower's eyes.
                thrower.getWorld().spawn(thrower.getEyeLocation(), org.bukkit.entity.SplashPotion.class, potion -> {
                    potion.setShooter(thrower);
                    potion.setVelocity(velocity);
                    setup.accept(potion);
                });
            }
        };
        context = new ModuleContext(plugin, config,
                new ConfigurateMessageService(data, getClass().getClassLoader(), "en", server),
                new ServiceRegistry(), scheduler, mock(CommandRegistrar.class), new EventBus(plugin));
        encounter = new EncounterController(server, battles, config.get(ShatteredCrownConfig.class), scheduler,
                context.messages());
        context.events().register(encounter);
        encounter.start();
        scheduler.advance(Duration.ZERO);
    }

    @AfterEach
    void stop() {
        encounter.close();
        MockBukkit.unmock();
    }

    @Test
    void naturalSixtyFivePercentGateInstallsTwelveMobsForOnePlayerAcrossAllAnchors() {
        for (Mob defender : defenders()) {
            defeat(defender);
        }
        crystals().forEach(this::hit);
        var crossing = hit(dragon);
        assertThat(crossing.isCancelled()).isFalse();
        dragon.setHealth(dragon.getHealth() - crossing.getFinalDamage());
        scheduler.advance(Duration.ZERO);
        assertThat(encounter.waveNumber()).isEqualTo(2);
        assertThat(dragon.getHealth()).isEqualTo(650);
        assertThat(defenders()).hasSize(12);
        var groups = defenders().stream().collect(Collectors.groupingBy(encounter::anchorId));
        assertThat(groups).hasSize(4);
        assertThat(defenders().stream().collect(Collectors.groupingBy(Entity::getType, Collectors.counting())))
                .isEqualTo(UNIT);
        for (var group : groups.values()) {
            assertThat(group).hasSizeBetween(3, 4);
        }
        assertThat(hit(dragon).isCancelled()).isTrue();
        assertThat(encounter.unlockedAttacks()).doesNotContain(EncounterController.AttackFamily.BOMBARDMENT);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 19, 20, 21, 68})
    void debugSnapshotsAllEndPlayersAndCapsRoundedSpeciesCountsWithoutLaterRescaling(int population) {
        for (int index = 1; index < population; index++) {
            var observer = server.addPlayer();
            observer.setGameMode(index % 2 == 0 ? org.bukkit.GameMode.CREATIVE : org.bukkit.GameMode.SPECTATOR);
            observer.teleport(new Location(end, 250, 64, 0));
        }
        encounter.debugWave(2, server.getConsoleSender());
        assertThat(encounter.wavePopulation()).isEqualTo(population);
        int capped = Math.min(population, 20);
        var expected = Map.of(EntityType.RAVAGER, (long) Math.ceil(capped * 0.7),
                EntityType.GUARDIAN, (long) Math.ceil(capped * 1.5), EntityType.PIGLIN_BRUTE, 2L * capped,
                EntityType.VINDICATOR, (long) Math.ceil(capped * 1.5), EntityType.BLAZE, (long) capped,
                EntityType.BREEZE, (long) capped, EntityType.EVOKER, (long) capped, EntityType.WITCH, (long) capped,
                EntityType.SILVERFISH, (long) capped);
        int total = expected.values().stream().mapToInt(Long::intValue).sum();
        assertThat(encounter.rosterUnits()).isEqualTo(capped);
        if (total <= 200) {
            assertThat(defenders()).hasSize(total);
            assertThat(defenders().stream().collect(Collectors.groupingBy(Entity::getType, Collectors.counting())))
                    .containsExactlyInAnyOrderEntriesOf(expected);
        } else {
            // The shared cap holds the rest of the roster back, evenly across the Anchors.
            assertThat(defenders()).hasSize(200);
        }
        for (var crystal : crystals()) {
            var group = defenders().stream().filter(mob -> encounter.anchorId(mob).equals(crystal.getUniqueId()))
                    .toList();
            int living = Math.min(total, 200);
            assertThat(group).hasSizeBetween(living / 4, (living + 3) / 4);
            if (total <= 200) {
                for (var species : UNIT.keySet()) {
                    assertThat(group.stream().filter(mob -> mob.getType() == species).count())
                            .isBetween(expected.get(species) / 4, (expected.get(species) + 3) / 4);
                }
            }
        }
        var roots = defenders();
        server.addPlayer().teleport(player.getLocation());
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).containsExactlyInAnyOrderElementsOf(roots);
        assertThat(encounter.wavePopulation()).isEqualTo(population);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = EntityType.class,
            names = {"RAVAGER", "GUARDIAN", "PIGLIN_BRUTE", "VINDICATOR", "BLAZE", "BREEZE", "EVOKER", "WITCH",
                    "SILVERFISH"})
    void eachSpeciesSurvivorHoldsItsOwnCrystalAndRainWaitsForAllFourCrystals(EntityType survivorType) {
        for (int index = 1; index < 8; index++) { // Eight players give even the rarest species one root per Anchor.
            server.addPlayer().teleport(player.getLocation());
        }
        encounter.debugWave(2, server.getConsoleSender());
        var objectives = crystals();
        for (Mob root : defenders()) {
            if (root.getType() != survivorType) {
                defeat(root);
            }
        }
        objectives.forEach(crystal -> assertThat(hit(crystal).isCancelled()).isTrue());
        assertThat(encounter.unlockedAttacks()).doesNotContain(EncounterController.AttackFamily.BOMBARDMENT);
        for (var crystal : objectives) {
            var survivors = defenders().stream().filter(mob -> encounter.anchorId(mob).equals(crystal.getUniqueId()))
                    .toList();
            survivors.forEach(this::defeat);
            assertThat(crystal.isGlowing()).isTrue();
            assertThat(encounter.unlockedAttacks()).doesNotContain(EncounterController.AttackFamily.BOMBARDMENT);
            assertThat(hit(crystal).isCancelled()).isTrue(); // Owned objective removes itself, suppressing explosion.
            assertThat(crystal.isValid()).isFalse();
        }
        assertThat(encounter.unlockedAttacks()).contains(EncounterController.AttackFamily.BOMBARDMENT);
        assertThat(hit(dragon).isCancelled()).isFalse();
    }

    @Test
    void missingSevenSpeciesRootsAreReplacedWithTheirSpeciesTuningAndNotCountedAsDeaths() {
        encounter.debugWave(2, server.getConsoleSender());
        var objective = encounter.anchorId(defenders().getFirst());
        var missing = defenders().stream().filter(mob -> encounter.anchorId(mob).equals(objective)).toList();
        var expectedSpecies = missing.stream().collect(Collectors.groupingBy(Entity::getType, Collectors.counting()));
        missing.forEach(Entity::remove);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).hasSize(12).doesNotContainAnyElementsOf(missing);
        var replacements = defenders().stream().filter(mob -> encounter.anchorId(mob).equals(objective)).toList();
        assertThat(replacements.stream().collect(Collectors.groupingBy(Entity::getType, Collectors.counting())))
                .isEqualTo(expectedSpecies);
        assertThat(replacements)
                .allMatch(mob -> mob.getHealth() == mob.getAttribute(Attribute.MAX_HEALTH).getDefaultValue());
        assertThat(hit(crystals().getFirst()).isCancelled()).isTrue();
        for (Mob root : replacements) {
            defeat(root);
            defeat(root); // Duplicate callbacks neither expose other Anchors nor replenish accepted deaths.
        }
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).hasSize(12 - missing.size());
        assertThat(crystals().stream().filter(EnderCrystal::isGlowing)).hasSize(1);
    }

    @Test
    void allSevenSpeciesAndRetiredAttributedEffectsRespectAlliesArrivalAndPublicCancellation() {
        server.addPlayer().teleport(player.getLocation());
        encounter.debugWave(2, server.getConsoleSender());
        var control = end.spawn(player.getLocation(), org.bukkit.entity.Enderman.class);
        var crystal = crystals().getFirst();
        var subjects = UNIT.keySet().stream().map(type -> defenders().stream().filter(mob -> mob.getType() == type)
                .findFirst().orElseThrow()).toList();
        for (Mob root : subjects) {
            var ally = defenders().stream().filter(mob -> mob != root).findFirst().orElseThrow();
            var retarget = new org.bukkit.event.entity.EntityTargetLivingEntityEvent(root, control,
                    org.bukkit.event.entity.EntityTargetEvent.TargetReason.TARGET_ATTACKED_ENTITY);
            server.getPluginManager().callEvent(retarget);
            assertThat(retarget.isCancelled()).isTrue();
            root.teleport(new Location(end, -150, 64, 0));
            scheduler.advance(Duration.ofSeconds(1));
            assertThat(root.getLocation().getX()).isEqualTo(-150); // No Anchor leash.
            assertThat(root.getTarget()).isSameAs(player);
            var shot = end.spawn(root.getLocation(), org.bukkit.entity.Arrow.class,
                    effect -> assertThat(encounter.inheritOwnership(effect, root)).isTrue());
            var source = DamageSource.builder(org.bukkit.damage.DamageType.ARROW).withDirectEntity(shot)
                    .withCausingEntity(root).build();
            for (Entity target : List.of(control, ally, dragon, crystal)) {
                var damage = new EntityDamageByEntityEvent(shot, target, EntityDamageEvent.DamageCause.PROJECTILE,
                        source, 10);
                server.getPluginManager().callEvent(damage);
                assertThat(damage.isCancelled()).isTrue();
            }
            player.teleport(new Location(end, 100, 50, 0));
            var arrival = new EntityDamageByEntityEvent(shot, player, EntityDamageEvent.DamageCause.PROJECTILE,
                    source, 10);
            server.getPluginManager().callEvent(arrival);
            assertThat(arrival.isCancelled()).isTrue();
            assertThat(root.getTarget()).isNull();
            player.teleport(new Location(end, 10, 64, 0));
            var canceled = new EntityDamageByEntityEvent(root, player, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                    DamageSource.builder(org.bukkit.damage.DamageType.MOB_ATTACK).withDirectEntity(root)
                            .withCausingEntity(root).build(),
                    10);
            canceled.setCancelled(true);
            server.getPluginManager().callEvent(canceled);
            assertThat(canceled.isCancelled()).isTrue();
            defeat(root);
            var delayed = new EntityDamageByEntityEvent(shot, control, EntityDamageEvent.DamageCause.PROJECTILE,
                    source, 10);
            server.getPluginManager().callEvent(delayed);
            assertThat(delayed.isCancelled()).isTrue();
            assertThat(encounter.ownsCombatant(shot)).isTrue();
        }
        var effects = end.getEntitiesByClass(org.bukkit.entity.Arrow.class);
        encounter.debugWave(2, server.getConsoleSender());
        assertThat(effects).noneMatch(Entity::isValid).noneMatch(encounter::ownsCombatant);
        assertThat(defenders()).hasSize(22);
        assertThat(control.isValid()).isTrue();
        assertThat(end.getEntitiesByClass(org.bukkit.entity.PiglinBrute.class))
                .allMatch(org.bukkit.entity.PiglinBrute::isImmuneToZombification);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"reset", "disable", "unload"})
    void secondWaveTerminationRemovesAllRootsAndInheritedEffectsWithoutTouchingOrdinaryMobs(String termination) {
        encounter.debugWave(2, server.getConsoleSender());
        var roots = defenders();
        var ordinary = end.spawn(player.getLocation(), org.bukkit.entity.Guardian.class);
        var shot = end.spawn(player.getLocation(), org.bukkit.entity.Arrow.class,
                effect -> encounter.inheritOwnership(effect, roots.getFirst()));
        if (termination.equals("reset")) {
            player.teleport(new Location(end, 100, 50, 0));
            scheduler.advance(Duration.ofSeconds(60));
        } else if (termination.equals("unload")) {
            server.getPluginManager().callEvent(new org.bukkit.event.world.WorldUnloadEvent(end));
        } else {
            encounter.close();
        }
        assertThat(roots).noneMatch(Entity::isValid);
        assertThat(crystals()).isEmpty();
        assertThat(shot.isValid()).isFalse();
        assertThat(ordinary.isValid()).isTrue();
        assertThat(encounter.waveNumber()).isZero();
    }

    @Test
    void remainingDefendersGlowOnceTenOrFewerAreAliveInWaveTwo() {
        encounter.debugWave(2, server.getConsoleSender());
        var all = defenders();
        assertThat(all).hasSize(12);
        defeat(all.get(0));
        scheduler.advance(Duration.ZERO);
        assertThat(defenders()).hasSize(11).noneMatch(Entity::isGlowing);
        defeat(all.get(1));
        scheduler.advance(Duration.ZERO);
        assertThat(defenders()).hasSize(10).allMatch(Entity::isGlowing);
    }

    @Test
    void remainingDefendersGlowOnceTenOrFewerAreAliveInWaveOne() {
        encounter.debugWave(1, server.getConsoleSender());
        var all = defenders();
        assertThat(all.size()).isGreaterThan(11);
        int toKill = all.size() - 11;
        for (int index = 0; index < toKill; index++) {
            defeat(all.get(index));
        }
        scheduler.advance(Duration.ZERO);
        assertThat(defenders()).hasSize(11).noneMatch(Entity::isGlowing);
        defeat(all.get(toKill));
        scheduler.advance(Duration.ZERO);
        assertThat(defenders()).hasSize(10).allMatch(Entity::isGlowing);
    }

    @Test
    void disabledRestartRecoveryRemovesAllSixPersistedSpeciesAndLateLoadedEffectsButPreservesOrdinaryMobs()
            throws Exception {
        encounter.close();
        var ordinary = end.spawn(player.getLocation(), org.bukkit.entity.Guardian.class);
        var stale = staleRoster();
        var plugin = MockBukkit.createMockPlugin("SecondWaveRecovery");
        var config = BasicConfigurationNode.root();
        config.node("enabled").set(false);
        var module = new ShatteredCrownModule();
        module.enable(new ModuleContext(plugin, config,
                new ConfigurateMessageService(data, getClass().getClassLoader(), "en", server),
                new ServiceRegistry(), scheduler, mock(CommandRegistrar.class), new EventBus(plugin)));
        assertThat(stale).noneMatch(Entity::isValid);
        var late = new java.util.ArrayList<>(staleRoster());
        var shot = end.spawn(player.getLocation(), org.bukkit.entity.Arrow.class);
        shot.getPersistentDataContainer().set(EncounterRecovery.ARTIFACT,
                org.bukkit.persistence.PersistentDataType.STRING, "defender-effect");
        late.add(shot);
        server.getPluginManager().callEvent(new org.bukkit.event.world.EntitiesLoadEvent(end.getChunkAt(0, 0), late));
        assertThat(late).noneMatch(Entity::isValid);
        assertThat(ordinary.isValid()).isTrue();
        assertThat(dragon.getHealth()).isEqualTo(200);
        assertThat(crystals()).isEmpty();
        module.disable();
    }

    @Test
    void witchSplashesBurningAllyWithFireResistanceBeforeHealingOrRegeneration() {
        encounter.debugWave(2, server.getConsoleSender());
        var witch = witch();
        var burning = ally(witch, 2);
        var dying = ally(witch, 1);
        burning.setFireTicks(100);
        dying.setHealth(2);
        scheduler.advance(Duration.ofSeconds(1));
        var thrown = supportPotions();
        assertThat(thrown).hasSize(1);
        assertThat(thrown.getFirst().getShooter()).isSameAs(witch);
        assertThat(thrown.getFirst().getEffects()).extracting(effect -> effect.getType())
                .containsExactly(PotionEffectType.FIRE_RESISTANCE);
        assertThat(thrown.getFirst().getEffects().iterator().next().getDuration()).isEqualTo(600);
        thrown.getFirst().remove();
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(supportPotions()).as("cooldown holds the next throw").isEmpty();
        burning.setFireTicks(0);
        scheduler.advance(Duration.ofSeconds(3));
        assertThat(supportPotions()).singleElement().satisfies(potion -> assertThat(potion.getEffects())
                .extracting(effect -> effect.getType()).containsExactly(PotionEffectType.INSTANT_HEALTH));
    }

    @Test
    void witchRegeneratesOnlyInjuredAlliesAndIgnoresFullHealthOnes() {
        encounter.debugWave(2, server.getConsoleSender());
        var witch = witch();
        var ally = ally(witch, 2);
        scheduler.advance(Duration.ofSeconds(2));
        assertThat(supportPotions()).isEmpty();
        ally.setHealth(ally.getHealth() - 5);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(supportPotions()).singleElement().satisfies(potion -> {
            assertThat(potion.getEffects()).extracting(effect -> effect.getType())
                    .containsExactly(PotionEffectType.REGENERATION);
            assertThat(potion.getEffects().iterator().next().getDuration()).isEqualTo(900);
        });
    }

    @Test
    void supportSplashHelpsOnlyFellowDefendersAndReplacesTheWitchsNextAttack() {
        encounter.debugWave(2, server.getConsoleSender());
        var witch = witch();
        var ally = ally(witch, 2);
        ally.setFireTicks(100);
        scheduler.advance(Duration.ofSeconds(1));
        var support = supportPotions().getFirst();
        var ordinary = end.spawn(player.getLocation(), org.bukkit.entity.Zombie.class);
        var affected = new java.util.HashMap<org.bukkit.entity.LivingEntity, Double>();
        for (var entity : List.<org.bukkit.entity.LivingEntity>of(ally, player, dragon, ordinary)) {
            affected.put(entity, 1.0);
        }
        var splash = new org.bukkit.event.entity.PotionSplashEvent(support, null, null, null, affected);
        server.getPluginManager().callEvent(splash);
        assertThat(splash.getIntensity(ally)).isEqualTo(1.0);
        assertThat(splash.getIntensity(player)).isZero();
        assertThat(splash.getIntensity(dragon)).isZero();
        assertThat(splash.getIntensity(ordinary)).isZero();
        var healing = end.spawn(witch.getEyeLocation(), org.bukkit.entity.SplashPotion.class,
                potion -> potion.setItem(CrownWitches.potion(CrownWitches.Kind.HEALING,
                        new ShatteredCrownConfig.WitchSupport(null, null, null, null, null, null))));
        assertThat(CrownWitches.harmedBy(healing, ordinary)).as("healing hurts undead").isTrue();
        assertThat(CrownWitches.harmedBy(healing, ally)).isFalse();
        assertThat(CrownWitches.harmedBy(support, ordinary)).isFalse();
        healing.remove();

        var attack = end.spawn(witch.getEyeLocation(), org.bukkit.entity.SplashPotion.class,
                potion -> potion.setShooter(witch));
        var launch = new org.bukkit.event.entity.ProjectileLaunchEvent(attack);
        server.getPluginManager().callEvent(launch);
        assertThat(launch.isCancelled()).isTrue();
        ally.setFireTicks(0);
        scheduler.advance(Duration.ofSeconds(3));
        var later = new org.bukkit.event.entity.ProjectileLaunchEvent(attack);
        server.getPluginManager().callEvent(later);
        assertThat(later.isCancelled()).isFalse();
    }

    @Test
    void disabledWitchSupportNeverThrows() throws Exception {
        encounter.close();
        var config = BasicConfigurationNode.root();
        config.node("world-key").set(end.getKey().toString());
        config.node("witch-support", "enabled").set(false);
        encounter = new EncounterController(server, battles, ShatteredCrownConfig.load(config), scheduler,
                context.messages());
        context.events().register(encounter);
        encounter.start();
        scheduler.advance(Duration.ZERO);
        encounter.debugWave(2, server.getConsoleSender());
        var witch = witch();
        ally(witch, 2).setFireTicks(100);
        scheduler.advance(Duration.ofSeconds(2));
        assertThat(supportPotions()).isEmpty();
    }

    @Test
    void witchSupportBoundsAreValidated() throws Exception {
        var config = BasicConfigurationNode.root();
        assertThat(ShatteredCrownConfig.load(config).witchSupport())
                .isEqualTo(new ShatteredCrownConfig.WitchSupport(true, 8.0, 3.0, 30.0, 4.0, 45.0));
        for (String key : List.of("range-blocks", "cooldown-seconds", "fire-resistance-seconds",
                "heal-threshold-health", "regeneration-seconds")) {
            var invalid = BasicConfigurationNode.root();
            invalid.node("witch-support", key).raw(0.5);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> ShatteredCrownConfig.load(invalid))
                    .rootCause().hasMessageContaining("shattered-crown.witch-support." + key);
        }
        var notBoolean = BasicConfigurationNode.root();
        notBoolean.node("witch-support", "enabled").raw("sometimes");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ShatteredCrownConfig.load(notBoolean))
                .hasMessageContaining("witch-support.enabled");
    }

    private org.bukkit.entity.Witch witch() {
        var witch = (org.bukkit.entity.Witch) defenders().stream().filter(org.bukkit.entity.Witch.class::isInstance)
                .findFirst().orElseThrow();
        witch.teleport(new Location(end, 30, 64, 30));
        return witch;
    }

    /** Moves a full-health non-witch defender beside the witch, away from every other defender. */
    private Mob ally(org.bukkit.entity.Witch witch, int index) {
        var ally = defenders().stream().filter(mob -> !(mob instanceof org.bukkit.entity.Witch))
                .filter(mob -> !(mob instanceof org.bukkit.entity.Blaze)).skip(index).findFirst().orElseThrow();
        ally.teleport(witch.getLocation().add(index + 1, 0, 0));
        return ally;
    }

    private List<org.bukkit.entity.ThrownPotion> supportPotions() {
        return end.getEntitiesByClass(org.bukkit.entity.ThrownPotion.class).stream().filter(Entity::isValid)
                .filter(CrownWitches::isSupport).toList();
    }

    private List<Entity> staleRoster() {
        return UNIT.keySet().stream().map(type -> {
            Entity entity = end.spawnEntity(player.getLocation(), type);
            entity.getPersistentDataContainer().set(EncounterRecovery.ARTIFACT,
                    org.bukkit.persistence.PersistentDataType.STRING, "defender");
            return entity;
        }).toList();
    }

    private List<Mob> defenders() {
        return end.getEntitiesByClass(Mob.class).stream().filter(Entity::isValid).filter(encounter::ownsCombatant)
                .toList();
    }

    private List<EnderCrystal> crystals() {
        return end.getEntitiesByClass(EnderCrystal.class).stream().filter(Entity::isValid).toList();
    }

    private EntityDamageEvent hit(Entity target) {
        var hit = new EntityDamageByEntityEvent(player, target, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                mock(DamageSource.class), 100000);
        server.getPluginManager().callEvent(hit);
        return hit;
    }

    private void defeat(Mob defender) {
        defender.setHealth(0);
        server.getPluginManager().callEvent(new org.bukkit.event.entity.EntityDeathEvent(defender,
                mock(DamageSource.class), List.of()));
    }
}
