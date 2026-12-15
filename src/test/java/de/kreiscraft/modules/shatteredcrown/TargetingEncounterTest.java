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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;
import org.mockbukkit.mockbukkit.world.WorldMock;
import org.spongepowered.configurate.BasicConfigurationNode;
import org.spongepowered.configurate.ConfigurationNode;

/** Defender targeting cadence, retained targets and kill-triggered refills at the Encounter boundary. */
class TargetingEncounterTest {
    @TempDir
    Path data;
    private ServerMock server;
    private PluginMock plugin;
    private WorldMock end;
    private EnderDragon dragon;
    private PlayerMock player;
    private MockScheduler scheduler;
    private ConfigurationNode config;
    private ModuleContext context;
    private DragonBattleAccess battles;
    private EncounterController encounter;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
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
        battles = new DragonBattleAccess() {
            @Override
            public void forgetDefenderTarget(Mob defender, org.bukkit.entity.Player player) {
                if (player.equals(defender.getTarget())) {
                    defender.setTarget(null);
                }
            }

            @Override
            public de.kreiscraft.platform.DragonFlightControl controlFlight(EnderDragon source, Runnable tick) {
                return new SimulatedDragonFlight(source, scheduler, tick);
            }

            @Override
            public org.bukkit.boss.DragonBattle battle(World world) {
                return world == end ? dragon.getDragonBattle() : null;
            }

            @Override
            public void preventDespawn(Mob defender) {
                defender.registerAttribute(Attribute.ATTACK_DAMAGE);
                defender.registerAttribute(Attribute.SPAWN_REINFORCEMENTS);
            }

            @Override
            public void disableEquipmentPickup(Mob defender) {}

            @Override
            public void faceWarningToViewer(org.bukkit.entity.TextDisplay warning) {}

            @Override
            public void prepareRangedDefender(Mob defender) {}

            @Override
            public void targetDefender(Mob defender, org.bukkit.entity.Player target) {
                defender.setTarget(target);
            }
        };
        config = BasicConfigurationNode.root();
        config.node("world-key").set(end.getKey().toString());
        config.node("enabled").set(true);
        context = new ModuleContext(plugin, config,
                new ConfigurateMessageService(data, getClass().getClassLoader(), "en", server),
                new ServiceRegistry(), scheduler, mock(CommandRegistrar.class), new EventBus(plugin));
    }

    @AfterEach
    void tearDown() {
        if (encounter != null) {
            encounter.close();
        }
        MockBukkit.unmock();
    }

    private void begin(int cap, int wave, int population) throws Exception {
        config.node("max-defenders").set(cap);
        encounter = new EncounterController(server, battles, config.get(ShatteredCrownConfig.class), scheduler,
                context.messages());
        context.events().register(encounter);
        encounter.start();
        scheduler.advance(Duration.ZERO);
        encounter.debugWave(wave, population, player);
    }

    private List<Mob> defenders() {
        return end.getEntitiesByClass(Mob.class).stream().filter(Entity::isValid)
                .filter(mob -> mob != dragon && !(mob instanceof org.bukkit.entity.Enderman)).toList();
    }

    private PlayerMock playerAt(double x, double z) {
        var other = server.addPlayer();
        other.teleport(new Location(end, x, 64, z));
        return other;
    }

    private void kill(Mob defender) {
        defender.setHealth(0);
        server.getPluginManager().callEvent(new org.bukkit.event.entity.EntityDeathEvent(defender,
                mock(org.bukkit.damage.DamageSource.class), List.of()));
    }

    @Test
    void defendersTargetTheNearestPlayerAndRetargetWithinASecondWhenThatPlayerPearlsAway() throws Exception {
        var far = playerAt(0, 100);
        far.setGameMode(GameMode.CREATIVE);
        begin(200, 1, 2);
        far.setGameMode(GameMode.SURVIVAL);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).isNotEmpty().allMatch(mob -> mob.getTarget() == player);
        player.teleport(new Location(end, 0, 64, -190));
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).allMatch(mob -> mob.getTarget() == far);
    }

    @Test
    void aDefenderKeepsItsTargetUntilSomeoneIsClearlyCloser() throws Exception {
        player.teleport(new Location(end, 0, 64, 150));
        var rival = playerAt(0, 149);
        rival.setGameMode(GameMode.CREATIVE);
        begin(200, 1, 1);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).isNotEmpty().allMatch(mob -> mob.getTarget() == player);
        rival.setGameMode(GameMode.SURVIVAL);
        scheduler.advance(Duration.ofSeconds(2));
        assertThat(defenders()).allMatch(mob -> mob.getTarget() == player);
        rival.teleport(new Location(end, 0, 64, 5));
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).allMatch(mob -> mob.getTarget() == rival);
    }

    @ParameterizedTest
    @ValueSource(strings = {"death", "quit", "creative", "spectator", "outside", "arrival"})
    void everyDefenderDropsAPlayerTheMomentTheyBecomeIneligible(String reason) throws Exception {
        var rival = playerAt(-10, 0);
        begin(200, 1, 2);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).anyMatch(mob -> mob.getTarget() == player);
        switch (reason) {
            case "death" -> {
                player.setHealth(0);
                server.getPluginManager().callEvent(new org.bukkit.event.entity.EntityDeathEvent(player,
                        mock(org.bukkit.damage.DamageSource.class), List.of()));
            }
            case "quit" -> player.disconnect();
            case "creative" -> player.setGameMode(GameMode.CREATIVE);
            case "spectator" -> player.setGameMode(GameMode.SPECTATOR);
            case "outside" -> player.teleport(new Location(end, 250, 64, 0));
            default -> player.teleport(new Location(end, 100, 50, 0));
        }
        assertThat(defenders()).allMatch(mob -> mob.getTarget() != player);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(defenders()).allMatch(mob -> mob.getTarget() == rival);
    }

    @Test
    void aKillReleasesTheNextQueuedDefenderWithoutRunningTheEscapeCheck() throws Exception {
        begin(16, 1, 1);
        var escaped = defenders().stream().filter(mob -> mob.getVehicle() == null && mob.getPassengers().isEmpty())
                .findFirst().orElseThrow();
        escaped.teleport(new Location(end, 300, 64, 0));
        var before = List.copyOf(defenders());
        before.stream().filter(mob -> mob != escaped).limit(8).forEach(this::kill);
        scheduler.advance(Duration.ZERO);
        assertThat(defenders()).anyMatch(mob -> !before.contains(mob));
        assertThat(escaped.getLocation().getX()).isEqualTo(300);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(escaped.getLocation().getX()).isLessThan(192);
    }

    @Test
    void aMassKillInOneTickRefillsToTheCapAndNewDefendersTargetImmediately() throws Exception {
        begin(16, 1, 1);
        scheduler.advance(Duration.ofSeconds(1));
        var before = List.copyOf(defenders());
        before.subList(0, 8).forEach(this::kill);
        scheduler.advance(Duration.ZERO);
        var fresh = defenders().stream().filter(mob -> !before.contains(mob)).toList();
        assertThat(defenders().size()).isBetween(13, 16);
        assertThat(fresh).isNotEmpty().allMatch(mob -> mob.getTarget() == player);
    }

    @Test
    void largeEncountersSpreadRetargetingOverTheSecondAndEveryDefenderGetsItsNearestPlayer() throws Exception {
        var players = new ArrayList<PlayerMock>(List.of(player));
        for (int i = 1; i < 20; i++) {
            players.add(playerAt(60 * Math.cos(i * 0.9) + i, 60 * Math.sin(i * 0.9)));
        }
        begin(200, 1, 20);
        players.forEach(each -> each.setGameMode(GameMode.CREATIVE));
        assertThat(defenders()).hasSize(200).allMatch(mob -> mob.getTarget() == null);
        players.forEach(each -> each.setGameMode(GameMode.SURVIVAL));
        scheduler.advance(Duration.ofMillis(50));
        long early = defenders().stream().filter(mob -> mob.getTarget() != null).count();
        assertThat(early).isBetween(1L, 199L);
        scheduler.advance(Duration.ofMillis(950));
        for (var mob : defenders()) {
            var nearest = players.stream()
                    .min(Comparator.comparingDouble(each -> each.getLocation().distanceSquared(mob.getLocation())))
                    .orElseThrow();
            assertThat(mob.getTarget()).isSameAs(nearest);
        }
    }

    @Test
    void defendersDyingMidCycleDoNotMakeOthersMissTheirTurn() throws Exception {
        begin(200, 1, 1);
        player.setGameMode(GameMode.CREATIVE);
        player.setGameMode(GameMode.SURVIVAL);
        assertThat(defenders()).allMatch(mob -> mob.getTarget() == null);
        scheduler.advance(Duration.ofMillis(250));
        defenders().stream().filter(mob -> mob.getTarget() != null).limit(5).toList().forEach(this::kill);
        scheduler.advance(Duration.ofMillis(750));
        assertThat(defenders()).isNotEmpty().allMatch(mob -> mob.getTarget() == player);
    }
}
