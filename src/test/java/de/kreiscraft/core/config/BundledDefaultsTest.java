package de.kreiscraft.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

class BundledDefaultsTest {

    private static final String BUNDLED = """
            core:
              language: en
              # new comment
              timezone: Europe/Berlin
            modules:
              combat:
                enabled: true
                tag-duration: 5s
                excluded-worlds: ["Lobby"]
              motd:
                enabled: true
                messages:
                  - "<gold>KREISCRAFT"
            """;

    private static ClassLoader jarWith(Path tmp, String resource, String content) throws IOException {
        Path jar = tmp.resolve("jar");
        Path file = jar.resolve(resource);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return new URLClassLoader(new URL[] {jar.toUri().toURL()}, null);
    }

    private static ConfigurationNode load(Path file) throws IOException {
        return YamlConfigurationLoader.builder().path(file).build().load();
    }

    @Test
    void addsMissingNestedKeysAndKeepsExistingValuesAndComments(@TempDir Path tmp) throws IOException {
        ClassLoader jar = jarWith(tmp, "config.yml", BUNDLED);
        Path live = tmp.resolve("config.yml");
        Files.writeString(live, """
                # header
                core:
                  language: de # mine
                modules:
                  combat:
                    enabled: false
                    excluded-worlds: []
                  custom: 1
                """);

        var added = BundledDefaults.addMissing(live, jar, "config.yml");

        assertThat(added).containsExactly(
                "core.timezone", "modules.combat.tag-duration", "modules.motd");
        String text = Files.readString(live);
        assertThat(text).contains("# header", "# mine", "# new comment", "  - \"<gold>KREISCRAFT\"");
        ConfigurationNode root = load(live);
        assertThat(root.node("core", "language").getString()).isEqualTo("de");
        assertThat(root.node("core", "timezone").getString()).isEqualTo("Europe/Berlin");
        assertThat(root.node("modules", "combat", "enabled").getBoolean()).isFalse();
        assertThat(root.node("modules", "combat", "tag-duration").getString()).isEqualTo("5s");
        assertThat(root.node("modules", "motd", "messages").childrenList()).hasSize(1);
    }

    @Test
    void preservesUserValuesAndKeysUnknownToTheBundle(@TempDir Path tmp) throws IOException {
        ClassLoader jar = jarWith(tmp, "config.yml", BUNDLED);
        Path live = tmp.resolve("config.yml");
        Files.writeString(live, """
                core:
                  language: de
                modules:
                  combat:
                    enabled: false
                    excluded-worlds: []
                  motd: null
                  custom: 1
                """);

        BundledDefaults.addMissing(live, jar, "config.yml");

        ConfigurationNode root = load(live);
        assertThat(root.node("core", "language").getString()).isEqualTo("de");
        assertThat(root.node("modules", "combat", "enabled").getBoolean()).isFalse();
        assertThat(root.node("modules", "combat", "excluded-worlds").childrenList()).isEmpty();
        assertThat(root.node("modules", "motd").isNull()).isTrue();
        assertThat(root.node("modules", "custom").getInt()).isEqualTo(1);
        assertThat(root.node("modules", "combat").childrenMap().keySet())
                .containsExactly("enabled", "tag-duration", "excluded-worlds");
    }

    @Test
    void leavesCompleteFileByteForByteUntouched(@TempDir Path tmp) throws IOException {
        ClassLoader jar = jarWith(tmp, "config.yml", BUNDLED);
        Path live = tmp.resolve("config.yml");
        String original = BUNDLED.replace("excluded-worlds: [\"Lobby\"]", "excluded-worlds: []")
                + "extra: true\n";
        Files.writeString(live, original);

        assertThat(BundledDefaults.addMissing(live, jar, "config.yml")).isEmpty();
        assertThat(Files.readString(live)).isEqualTo(original);
    }

    @Test
    void fillsAnEmptyFileWithTheBundledContent(@TempDir Path tmp) throws IOException {
        ClassLoader jar = jarWith(tmp, "config.yml", BUNDLED);
        Path live = tmp.resolve("config.yml");
        Files.writeString(live, "");

        assertThat(BundledDefaults.addMissing(live, jar, "config.yml")).containsExactly("core", "modules");
        assertThat(load(live).node("modules", "combat", "tag-duration").getString()).isEqualTo("5s");
    }

    @Test
    void skipsMissingFilesAndMissingResources(@TempDir Path tmp) throws IOException {
        ClassLoader jar = jarWith(tmp, "config.yml", BUNDLED);
        Path live = tmp.resolve("config.yml");
        assertThat(BundledDefaults.addMissing(live, jar, "config.yml")).isEmpty();
        assertThat(live).doesNotExist();

        Files.writeString(live, "a: 1\n");
        assertThat(BundledDefaults.addMissing(live, jar, "other.yml")).isEmpty();
        assertThat(Files.readString(live)).isEqualTo("a: 1\n");
    }

    @Test
    void failedReplaceKeepsTheOriginalFileAndCleansUp(@TempDir Path tmp) throws IOException {
        ClassLoader jar = jarWith(tmp, "config.yml", BUNDLED);
        Path dir = Files.createDirectories(tmp.resolve("data"));
        Path live = dir.resolve("config.yml");
        Files.writeString(live, "core: {}\n");

        assertThatThrownBy(() -> BundledDefaults.addMissing(live, jar, "config.yml", (source, target) -> {
            throw new IOException("boom");
        })).hasMessage("boom");

        assertThat(Files.readString(live)).isEqualTo("core: {}\n");
        try (var files = Files.list(dir)) {
            assertThat(files).containsExactly(live);
        }
    }

    @Test
    void bundledLanguageFilesGainKeysMissingOnTheServer(@TempDir Path tmp) throws IOException {
        Path live = tmp.resolve("en.yml");
        Files.writeString(live, "prefix: \"<gray>[<gold>Mine</gold>]</gray>\"\n");

        var added = BundledDefaults.addMissing(live, getClass().getClassLoader(), "lang/en.yml");

        assertThat(added).contains("core");
        ConfigurationNode root = load(live);
        assertThat(root.node("prefix").getString()).isEqualTo("<gray>[<gold>Mine</gold>]</gray>");
        assertThat(root.node("core", "reload", "success").getString()).isNotBlank();
    }
}
