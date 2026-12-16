package de.kreiscraft.modules.startsequence;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.core.config.serializers.KreiscraftSerializers;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurationOptions;
import org.spongepowered.configurate.serialize.TypeSerializerCollection;

class StartSequenceConfigTest {

    private static CommentedConfigurationNode rootNode() {
        TypeSerializerCollection serializers = KreiscraftSerializers.builder().build();
        return CommentedConfigurationNode.root(ConfigurationOptions.defaults().serializers(serializers));
    }

    @Test
    void defaults_whenNodeIsEmpty_areApplied() throws Exception {
        CommentedConfigurationNode node = rootNode();

        StartSequenceConfig cfg = node.get(StartSequenceConfig.class);

        assertThat(cfg).isNotNull();
        assertThat(cfg.countdown()).isEqualTo(Duration.ofSeconds(10));
        assertThat(cfg.initialBorderSize()).isEqualTo(50.0);
        assertThat(cfg.targetBorderSize()).isEqualTo(30_000_000.0);
        assertThat(cfg.phase1Distance()).isEqualTo(5_000.0);
        assertThat(cfg.phase1Speed()).isEqualTo(20.0);
    }

    @Test
    void fields_whenFullYaml_areDeserializedCorrectly() throws Exception {
        CommentedConfigurationNode node = rootNode();
        node.node("countdown").set("5s");
        node.node("initial-border-size").set(100.0);
        node.node("target-border-size").set(5_000_000.0);
        node.node("phase1-distance").set(2_000.0);
        node.node("phase1-speed").set(5.0);

        StartSequenceConfig cfg = node.get(StartSequenceConfig.class);

        assertThat(cfg).isNotNull();
        assertThat(cfg.countdown()).isEqualTo(Duration.ofSeconds(5));
        assertThat(cfg.initialBorderSize()).isEqualTo(100.0);
        assertThat(cfg.targetBorderSize()).isEqualTo(5_000_000.0);
        assertThat(cfg.phase1Distance()).isEqualTo(2_000.0);
        assertThat(cfg.phase1Speed()).isEqualTo(5.0);
    }

    @Test
    void roundTrip_preservesValues() throws Exception {
        CommentedConfigurationNode node = rootNode();
        StartSequenceConfig original = new StartSequenceConfig(
                Duration.ofSeconds(15), 75.0, 20_000_000.0, 3_000.0, 12.5);
        node.set(StartSequenceConfig.class, original);

        StartSequenceConfig restored = node.get(StartSequenceConfig.class);

        assertThat(restored).isEqualTo(original);
    }
}
