package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.Set;
import org.junit.jupiter.api.Test;

class StatsMapperTest {

    private static final MaterialCatalog CATALOG = new MaterialCatalog(
            Set.of("minecraft:stone", "minecraft:deepslate", "minecraft:oak_log", "minecraft:coal_ore",
                    "minecraft:dirt", "minecraft:cake", "minecraft:crimson_stem", "minecraft:ancient_debris"),
            Set.of("minecraft:bread", "minecraft:apple"),
            Set.of("minecraft:oak_log", "minecraft:crimson_stem"),
            Set.of("minecraft:coal_ore", "minecraft:ancient_debris"));

    private final StatsMapper mapper = new StatsMapper(CATALOG, Set.of("minecraft:zombie", "minecraft:creeper"),
            Set.of("minecraft:cow", "minecraft:pig"));

    private double stat(RawStats raw, String key) {
        return mapper.map(raw).stats().get(key);
    }

    @Test
    void everyStatKeyIsPresentEvenForAPlayerWithNothing() {
        var reading = mapper.map(RawStats.builder().build());

        assertThat(reading.stats()).containsOnlyKeys(StatKeys.ALL);
        assertThat(reading.stats().values()).containsOnly(0.0);
        assertThat(reading.distanceByMode()).containsOnlyKeys("walk", "sprint", "crouch", "swim", "walkOnWater",
                "walkUnderWater", "climb", "fall", "fly", "elytra", "boat", "minecart", "horse", "pig", "strider",
                "happyGhast", "nautilus");
    }

    @Test
    void ticksBecomeSecondsAndCentimetresBecomeBlocks() {
        RawStats raw = RawStats.builder().count(VanillaStat.PLAY_ONE_MINUTE, 72_000).count(VanillaStat.SNEAK_TIME, 50)
                .count(VanillaStat.WALK_ONE_CM, 12_345).build();

        assertThat(stat(raw, StatKeys.PLAYTIME_SECONDS)).isEqualTo(3600.0);
        assertThat(stat(raw, StatKeys.SNEAK_SECONDS)).isEqualTo(2.5);
        assertThat(mapper.map(raw).distanceByMode().get("walk")).isEqualTo(123.45);
    }

    @Test
    void damageIsStoredInTenthsOfAHealthPoint() {
        RawStats raw = RawStats.builder().count(VanillaStat.DAMAGE_DEALT, 255).count(VanillaStat.DAMAGE_TAKEN, 40)
                .count(VanillaStat.DAMAGE_BLOCKED_BY_SHIELD, 15).build();

        assertThat(stat(raw, StatKeys.DAMAGE_DEALT)).isEqualTo(25.5);
        assertThat(stat(raw, StatKeys.DAMAGE_TAKEN)).isEqualTo(4.0);
        assertThat(stat(raw, StatKeys.DAMAGE_BLOCKED_BY_SHIELD)).isEqualTo(1.5);
    }

    @Test
    void plainCountersMapOneToOne() {
        RawStats raw = RawStats.builder().count(VanillaStat.DEATHS, 3).count(VanillaStat.PLAYER_KILLS, 2)
                .count(VanillaStat.JUMP, 99).count(VanillaStat.DROP_COUNT, 8).count(VanillaStat.FISH_CAUGHT, 4)
                .count(VanillaStat.RAID_WIN, 1).count(VanillaStat.ANIMALS_BRED, 6)
                .count(VanillaStat.TRADED_WITH_VILLAGER, 7).count(VanillaStat.CHEST_OPENED, 11)
                .count(VanillaStat.ITEM_ENCHANTED, 5).count(VanillaStat.BELL_RING, 9)
                .count(VanillaStat.TARGET_HIT, 12).count(VanillaStat.SLEEP_IN_BED, 13).build();

        assertThat(mapper.map(raw).stats()).containsEntry(StatKeys.DEATHS, 3.0)
                .containsEntry(StatKeys.PLAYER_KILLS, 2.0).containsEntry(StatKeys.JUMPS, 99.0)
                .containsEntry(StatKeys.ITEMS_DROPPED, 8.0).containsEntry(StatKeys.FISH_CAUGHT, 4.0)
                .containsEntry(StatKeys.RAIDS_WON, 1.0).containsEntry(StatKeys.ANIMALS_BRED, 6.0)
                .containsEntry(StatKeys.VILLAGER_TRADES, 7.0).containsEntry(StatKeys.CHESTS_OPENED, 11.0)
                .containsEntry(StatKeys.ITEMS_ENCHANTED, 5.0).containsEntry(StatKeys.BELLS_RUNG, 9.0)
                .containsEntry(StatKeys.TARGETS_HIT, 12.0).containsEntry(StatKeys.SLEEPS_IN_BED, 13.0);
    }

    @Test
    void distanceBlocksIsTheSumOfEveryModeIncludingFalling() {
        RawStats.Builder raw = RawStats.builder();
        long cm = 100;
        for (VanillaStat stat : VanillaStat.values()) {
            if (stat.distanceMode() != null) {
                raw.count(stat, cm);
                cm += 137;
            }
        }
        var reading = mapper.map(raw.build());

        double sum = reading.distanceByMode().values().stream().mapToDouble(Double::doubleValue).sum();
        assertThat(reading.stats().get(StatKeys.DISTANCE_BLOCKS)).isCloseTo(sum, within(1e-9));
        assertThat(reading.distanceByMode()).hasSize(17);
        assertThat(reading.stats().get(StatKeys.FALL_DISTANCE_BLOCKS)).isEqualTo(reading.distanceByMode().get("fall"));
        assertThat(reading.stats().get(StatKeys.ELYTRA_DISTANCE_BLOCKS))
                .isEqualTo(reading.distanceByMode().get("elytra"));
    }

    @Test
    void blocksMinedSumsEveryBlockAndTreesAndOresAreSubsets() {
        RawStats raw = RawStats.builder().mined("minecraft:stone", 100).mined("minecraft:oak_log", 7)
                .mined("minecraft:crimson_stem", 3).mined("minecraft:coal_ore", 20)
                .mined("minecraft:ancient_debris", 2).build();

        assertThat(stat(raw, StatKeys.BLOCKS_MINED)).isEqualTo(132.0);
        assertThat(stat(raw, StatKeys.TREES_CHOPPED)).isEqualTo(10.0);
        assertThat(stat(raw, StatKeys.ORES_MINED)).isEqualTo(22.0);
    }

    @Test
    void mealsPlacedBlocksAndTotemsAreDerivedFromItemUse() {
        RawStats raw = RawStats.builder().used("minecraft:bread", 5).used("minecraft:apple", 2)
                .used("minecraft:cake", 40).used("minecraft:stone", 64).used("minecraft:dirt", 6)
                .used("minecraft:totem_of_undying", 3).used("minecraft:diamond_sword", 99).build();

        assertThat(stat(raw, StatKeys.MEALS_EATEN)).isEqualTo(7.0);
        assertThat(stat(raw, StatKeys.BLOCKS_PLACED)).isEqualTo(110.0);
        assertThat(stat(raw, StatKeys.TOTEMS_USED)).isEqualTo(3.0);
    }

    @Test
    void craftedAndPickedUpSumEveryItem() {
        RawStats raw = RawStats.builder().crafted("minecraft:stick", 8).crafted("minecraft:torch", 4)
                .pickedUp("minecraft:dirt", 30).pickedUp("minecraft:stick", 1).build();

        assertThat(stat(raw, StatKeys.ITEMS_CRAFTED)).isEqualTo(12.0);
        assertThat(stat(raw, StatKeys.ITEMS_PICKED_UP)).isEqualTo(31.0);
    }

    @Test
    void mobKillsCountOnlyHostileTypesAndAnimalKillsOnlyConfiguredAnimals() {
        RawStats raw = RawStats.builder().killed("minecraft:zombie", 10).killed("minecraft:creeper", 5)
                .killed("minecraft:cow", 4).killed("minecraft:pig", 1).killed("minecraft:villager", 99).build();

        assertThat(stat(raw, StatKeys.MOB_KILLS)).isEqualTo(15.0);
        assertThat(stat(raw, StatKeys.ANIMAL_KILLS)).isEqualTo(5.0);
    }

    @Test
    void favouritesAreTheTopFiveMostFirstWithDisplayNames() {
        RawStats.Builder raw = RawStats.builder().mined("minecraft:deepslate", 50).mined("minecraft:stone", 50)
                .mined("minecraft:dirt", 10).mined("minecraft:oak_log", 4).mined("minecraft:coal_ore", 3)
                .mined("minecraft:crimson_stem", 2).mined("minecraft:ancient_debris", 1);

        var mined = mapper.map(raw.build()).tallies().get("mined");

        assertThat(mined).extracting(Tally::id).containsExactly("minecraft:deepslate", "minecraft:stone",
                "minecraft:dirt", "minecraft:oak_log", "minecraft:coal_ore");
        assertThat(mined.getFirst()).isEqualTo(new Tally("minecraft:deepslate", "Deepslate", 50));
    }

    @Test
    void killedFavouritesOnlyListHostileTypesAndPlacedOnlyBlocks() {
        RawStats raw = RawStats.builder().killed("minecraft:zombie", 3).killed("minecraft:cow", 30)
                .used("minecraft:stone", 8).used("minecraft:bread", 9).build();

        var reading = mapper.map(raw);

        assertThat(reading.tallies().get("killed")).containsExactly(new Tally("minecraft:zombie", "Zombie", 3));
        assertThat(reading.tallies().get("placed")).containsExactly(new Tally("minecraft:stone", "Stone", 8));
    }

    @Test
    void breedingIsNotPartOfAReadingSoStoredCountsSurviveARefresh() {
        var reading = mapper.map(RawStats.builder().build());

        assertThat(reading.tallies()).containsOnlyKeys("mined", "placed", "killed");
    }

    @Test
    void displayNamesTitleCaseTheKey() {
        assertThat(StatsMapper.displayName("minecraft:zombified_piglin")).isEqualTo("Zombified Piglin");
    }
}
