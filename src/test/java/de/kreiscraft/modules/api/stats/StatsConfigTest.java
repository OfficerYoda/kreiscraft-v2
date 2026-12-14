package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.core.config.serializers.KreiscraftSerializers;
import de.kreiscraft.modules.api.ApiConfig;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

class StatsConfigTest {

    private static ApiConfig load(String yaml) throws Exception {
        return YamlConfigurationLoader.builder()
                .source(() -> new java.io.BufferedReader(new StringReader(yaml)))
                .defaultOptions(o -> o.serializers(KreiscraftSerializers.builder().build()))
                .build().load().get(ApiConfig.class);
    }

    @Test
    void missingStatsBlockYieldsDefaults() throws Exception {
        StatsConfig stats = load("enabled: true\n").stats();

        assertThat(stats.enabled()).isTrue();
        assertThat(stats.refreshSeconds()).isEqualTo(60);
        assertThat(stats.batchSize()).isEqualTo(5);
        assertThat(stats.sweepHours()).isEqualTo(24);
        assertThat(stats.exclude()).isEmpty();
        assertThat(stats.passiveAnimals()).hasSize(27).contains("cow", "trader_llama", "mooshroom", "nautilus");
    }

    @Test
    void parsesEveryKey() throws Exception {
        StatsConfig stats = load("""
                stats:
                  enabled: false
                  refresh-seconds: 30
                  batch-size: 2
                  sweep-hours: 12
                  exclude: ["00000000-0000-0000-0000-000000000001"]
                  passive-animals: ["cow", "pig"]
                """).stats();

        assertThat(stats.enabled()).isFalse();
        assertThat(stats.refreshSeconds()).isEqualTo(30);
        assertThat(stats.batchSize()).isEqualTo(2);
        assertThat(stats.sweepHours()).isEqualTo(12);
        assertThat(stats.exclude()).containsExactly(new UUID(0, 1));
        assertThat(stats.passiveAnimals()).containsExactly("cow", "pig");
    }

    @Test
    void nonPositiveNumbersFallBackToDefaults() throws Exception {
        StatsConfig stats = load("stats:\n  refresh-seconds: 0\n  batch-size: -1\n  sweep-hours: 0\n").stats();

        assertThat(stats.refreshSeconds()).isEqualTo(60);
        assertThat(stats.batchSize()).isEqualTo(5);
        assertThat(stats.sweepHours()).isEqualTo(24);
    }

    @Test
    void bundledConfigYamlDeclaresTheDefaults() throws Exception {
        String yaml = Files.readString(Path.of("src/main/resources/config.yml"));
        var root = YamlConfigurationLoader.builder()
                .source(() -> new java.io.BufferedReader(new StringReader(yaml)))
                .defaultOptions(o -> o.serializers(KreiscraftSerializers.builder().build()))
                .build().load();

        StatsConfig stats = root.node("modules", "api").get(ApiConfig.class).stats();

        assertThat(root.node("modules", "api", "stats", "enabled").getBoolean()).isTrue();
        assertThat(stats).isEqualTo(new StatsConfig(null, 0, 0, 0, null, null));
    }
}
