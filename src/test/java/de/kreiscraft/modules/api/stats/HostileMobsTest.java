package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class HostileMobsTest {

    @Test
    void fallbackIsTheFortyTwoMonsterHunterMonsters() {
        assertThat(HostileMobs.FALLBACK).hasSize(42).contains("minecraft:zombified_piglin", "minecraft:creeper")
                .doesNotContain("minecraft:cow");
    }

    @Test
    void criteriaOfTheAdvancementWinWhenPresent() {
        assertThat(HostileMobs.fromCriteria(List.of("minecraft:blaze", "creeper"))).containsExactlyInAnyOrder(
                "minecraft:blaze", "minecraft:creeper");
    }

    @Test
    void noCriteriaFallsBack() {
        assertThat(HostileMobs.fromCriteria(List.of())).isEqualTo(HostileMobs.FALLBACK);
        assertThat(HostileMobs.fromCriteria(null)).isEqualTo(HostileMobs.FALLBACK);
    }

    @Test
    void keysGetTheMinecraftNamespace() {
        assertThat(HostileMobs.ids(List.of("trader_llama", "minecraft:cow", " "))).containsExactlyInAnyOrder(
                "minecraft:trader_llama", "minecraft:cow");
    }
}
