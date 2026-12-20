package de.kreiscraft.modules.motd;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

class MotdListenerTest {

    /** Always picks index {@code value} (clamped to the bound). */
    private static RandomGenerator fixed(int value) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                return value;
            }

            @Override
            public int nextInt(int bound) {
                return Math.min(value, bound - 1);
            }
        };
    }

    private static MotdListener listener(List<String> messages, RandomGenerator random) {
        return new MotdListener(() -> new MotdConfig(messages), random);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    @Test
    void picksTheEntryTheRandomChooses() {
        MotdListener listener = listener(List.of("<red>one", "<green>two", "three"), fixed(1));

        assertThat(listener.pick()).map(MotdListenerTest::plain).contains("two");
    }

    @Test
    void anEmptyListKeepsTheVanillaMotd() {
        assertThat(listener(List.of(), fixed(0)).pick()).isEmpty();
        assertThat(new MotdListener(() -> new MotdConfig(null), fixed(0)).pick()).isEmpty();
    }

    @Test
    void supportsSpriteTags() {
        MotdListener listener = listener(List.of("<sprite:\"minecraft:items\":\"item/crafting_table\"> Hi"), fixed(0));

        Component motd = listener.pick().orElseThrow();

        assertThat(contains(motd, ObjectComponent.class)).isTrue();
    }

    @Test
    void aConfigChangeAppliesOnTheNextPing() {
        AtomicReference<MotdConfig> config = new AtomicReference<>(new MotdConfig(List.of("old")));
        MotdListener listener = new MotdListener(config::get, fixed(0));
        assertThat(listener.pick()).map(MotdListenerTest::plain).contains("old");

        config.set(new MotdConfig(List.of("new")));

        assertThat(listener.pick()).map(MotdListenerTest::plain).contains("new");
    }

    @Test
    void anEntryCanSpanTwoLines() {
        MotdListener listener = listener(List.of("<gold>top<newline><gray>bottom"), fixed(0));

        assertThat(listener.pick()).map(MotdListenerTest::plain).contains("top\nbottom");
    }

    @Test
    void repeatedPingsReuseParsedComponentsUntilConfigChanges() {
        AtomicReference<MotdConfig> config =
                new AtomicReference<>(new MotdConfig(List.of("<red>first", "<blue>second")));
        MotdListener listener = new MotdListener(config::get, fixed(0));

        Component first = listener.pick().orElseThrow();
        assertThat(listener.pick().orElseThrow()).isSameAs(first);

        config.set(new MotdConfig(List.of()));
        assertThat(listener.pick()).isEmpty();

        config.set(new MotdConfig(List.of("<green>updated")));
        Component updated = listener.pick().orElseThrow();
        assertThat(plain(updated)).isEqualTo("updated");
        assertThat(listener.pick().orElseThrow()).isSameAs(updated);
    }

    private static boolean contains(Component component, Class<? extends Component> type) {
        if (type.isInstance(component)) {
            return true;
        }
        return component.children().stream().anyMatch(child -> contains(child, type));
    }
}
