package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.stats.Stat;
import org.bukkit.Statistic;
import org.bukkit.craftbukkit.CraftStatistic;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Verifies every {@link VanillaStat#jsonKey()} against Paper's real {@link CraftStatistic} mapping
 * so offline JSON reads stay in sync across Minecraft updates.
 */
class VanillaStatJsonKeysNmsTest {

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void everyVanillaStatJsonKeyMatchesPaperCraftStatistic() {
        for (VanillaStat stat : VanillaStat.values()) {
            Statistic bukkit = Statistic.valueOf(stat.name());
            Stat<?> nms = CraftStatistic.getNMSStatistic(bukkit);
            assertThat(nms).as("NMS stat for %s", stat).isNotNull();
            assertThat(stat.jsonKey()).as("JSON key for %s", stat).isEqualTo(nms.getValue().toString());
        }
    }
}
