package de.kreiscraft.modules.dragonegg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.kreiscraft.core.config.serializers.KreiscraftSerializers;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.BasicConfigurationNode;
import org.spongepowered.configurate.ConfigurationOptions;

class DragonEggConfigTest {
    @Test
    void missingSettingsRetainTwoMinuteAndTwentyFourHourDefaults() {
        var config = new DragonEggConfig(null, null);
        assertThat(config.pingInterval()).isEqualTo(Duration.ofMinutes(2));
        assertThat(config.offlineDropDelay()).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void yamlDurationsDeserializeAndInvalidValuesAreRejected() throws Exception {
        var node = BasicConfigurationNode.root(ConfigurationOptions.defaults()
                .serializers(KreiscraftSerializers.builder().build()));
        node.node("ping-interval").set("5s");
        node.node("offline-drop-delay").set("1m");
        var config = node.get(DragonEggConfig.class);
        assertThat(config.pingInterval()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.offlineDropDelay()).isEqualTo(Duration.ofMinutes(1));
        for (Duration invalid : new Duration[] {Duration.ZERO, Duration.ofMillis(999), Duration.ofDays(366)}) {
            assertThatThrownBy(() -> new DragonEggConfig(invalid, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new DragonEggConfig(null, invalid))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
