package de.kreiscraft.modules.api.stats;

import de.kreiscraft.testsupport.MockScheduler;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.EntityType;
import org.bukkit.event.entity.EntityBreedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class StatsCollectorTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dir;

    private final MockScheduler scheduler = new MockScheduler();
    private ServerMock server;
    private StatsStore store;
    private StatsSnapshotHolder holder;
    private StatsCollector collector;
    private PlayerMock alice;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        alice = server.addPlayer("Alice");
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        holder = new StatsSnapshotHolder();
        StatsService service = new StatsService(store, holder, Set.of(), Runnable::run, CLOCK,
                Logger.getLogger("test"), scheduler, StatsService.DEFAULT_REBUILD_DELAY);
        service.initialize(Set.of(alice.getUniqueId()));
        collector = new StatsCollector(service, CLOCK, new StatsConfig(true, 0, 0, 0, null, null), server);
        collector.playerOnline(alice);
    }

    @AfterEach
    void tearDown() {
        store.close();
        MockBukkit.unmock();
    }

    @Test
    void readsVanillaStatisticsIntoApiUnits() {
        alice.setStatistic(Statistic.PLAY_ONE_MINUTE, 72_000);
        alice.setStatistic(Statistic.WALK_ONE_CM, 5_000);
        alice.setStatistic(Statistic.FALL_ONE_CM, 2_500);
        alice.setStatistic(Statistic.DAMAGE_DEALT, 125);
        alice.setStatistic(Statistic.MINE_BLOCK, Material.STONE, 40);
        alice.setStatistic(Statistic.MINE_BLOCK, Material.OAK_LOG, 6);
        alice.setStatistic(Statistic.MINE_BLOCK, Material.DIAMOND_ORE, 2);
        alice.setStatistic(Statistic.USE_ITEM, Material.COBBLESTONE, 30);
        alice.setStatistic(Statistic.USE_ITEM, Material.BREAD, 5);
        alice.setStatistic(Statistic.USE_ITEM, Material.TOTEM_OF_UNDYING, 1);
        alice.setStatistic(Statistic.CRAFT_ITEM, Material.STICK, 8);
        alice.setStatistic(Statistic.PICKUP, Material.DIRT, 12);
        alice.setStatistic(Statistic.KILL_ENTITY, EntityType.ZOMBIE, 7);
        alice.setStatistic(Statistic.KILL_ENTITY, EntityType.COW, 3);

        StatsReading reading = collector.read(alice);

        assertThat(reading.stats()).containsEntry(StatKeys.PLAYTIME_SECONDS, 3600.0)
                .containsEntry(StatKeys.DAMAGE_DEALT, 12.5).containsEntry(StatKeys.BLOCKS_MINED, 48.0)
                .containsEntry(StatKeys.TREES_CHOPPED, 6.0).containsEntry(StatKeys.ORES_MINED, 2.0)
                .containsEntry(StatKeys.BLOCKS_PLACED, 30.0).containsEntry(StatKeys.MEALS_EATEN, 5.0)
                .containsEntry(StatKeys.TOTEMS_USED, 1.0).containsEntry(StatKeys.ITEMS_CRAFTED, 8.0)
                .containsEntry(StatKeys.ITEMS_PICKED_UP, 12.0).containsEntry(StatKeys.MOB_KILLS, 7.0)
                .containsEntry(StatKeys.ANIMAL_KILLS, 3.0).containsEntry(StatKeys.DISTANCE_BLOCKS, 75.0)
                .containsEntry(StatKeys.FALL_DISTANCE_BLOCKS, 25.0);
        assertThat(reading.distanceByMode()).containsEntry("walk", 50.0).containsEntry("fall", 25.0);
        assertThat(reading.tallies().get("mined").getFirst()).isEqualTo(new Tally("minecraft:stone", "Stone", 40));
        assertThat(reading.tallies().get("killed")).containsExactly(new Tally("minecraft:zombie", "Zombie", 7));
    }

    @Test
    void everyVanillaStatNameExistsOnThisServerVersion() {
        for (VanillaStat stat : VanillaStat.values()) {
            assertThat(Statistic.valueOf(stat.name())).isNotNull();
        }
    }

    @Test
    void breedingAnAnimalCountsForTheBreeder() {
        EntityBreedEvent event = mock(EntityBreedEvent.class);
        when(event.getBreeder()).thenReturn(alice);
        when(event.getEntityType()).thenReturn(EntityType.COW);

        collector.onBreed(event);
        collector.onBreed(event);

        StoredPlayer stored = loadPlayers().getFirst();
        assertThat(stored.tallies().get("bred")).containsExactly(new Tally("minecraft:cow", "Cow", 2));
    }

    @Test
    void breedingWithoutAPlayerBreederCountsForNobody() {
        EntityBreedEvent event = mock(EntityBreedEvent.class);
        when(event.getBreeder()).thenReturn(mock(org.bukkit.entity.Cow.class));
        when(event.getEntityType()).thenReturn(EntityType.COW);

        collector.onBreed(event);

        assertThat(loadPlayers().getFirst().tallies()).doesNotContainKey("bred");
    }

    private java.util.List<StoredPlayer> loadPlayers() {
        try {
            return store.loadPlayers();
        } catch (StatsStoreException e) {
            throw new IllegalStateException(e);
        }
    }
}
