package de.kreiscraft.shared.preferences;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Particle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerPreferencesDataTest {

    private static final UUID ALICE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID BOB = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void missingFile_loadsAsEmpty(@TempDir Path tmp) throws IOException {
        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();

        assertThat(data.get()).isEmpty();
        assertThat(data.get()).isInstanceOf(java.util.concurrent.ConcurrentMap.class);
    }

    @Test
    void roundTrip_persistsEveryPreferenceAndEveryCombatDisplay(@TempDir Path tmp)
            throws IOException {
        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();
        DefaultPlayerPreferencesService service = new DefaultPlayerPreferencesService(data);

        service.setLanguage(ALICE, PlayerLanguage.EN);
        service.setClickThrough(ALICE, false);
        service.setEffectsEnabled(ALICE, true);
        service.setEffectsParticle(ALICE, Particle.FLAME);
        service.setTpsBarEnabled(ALICE, true);
        service.setTpsBarEnabled(BOB, false);

        Map<UUID, CombatDisplay> displays = new HashMap<>();
        for (CombatDisplay display : CombatDisplay.values()) {
            UUID id = UUID.randomUUID();
            displays.put(id, display);
            service.setCombatDisplay(id, display);
        }

        data.flushIfDirty();

        PlayerPreferencesData reloaded = new PlayerPreferencesData(tmp);
        reloaded.load();
        DefaultPlayerPreferencesService afterReconnect =
                new DefaultPlayerPreferencesService(reloaded);

        PlayerPreferences alice = afterReconnect.preferences(ALICE);
        assertThat(alice.language()).contains(PlayerLanguage.EN);
        assertThat(alice.clickThrough()).contains(false);
        assertThat(alice.effectsEnabled()).contains(true);
        assertThat(alice.effectsParticle()).contains(Particle.FLAME);
        assertThat(alice.tpsBarEnabled()).contains(true);
        assertThat(afterReconnect.preferences(BOB).tpsBarEnabled()).contains(false);

        for (Map.Entry<UUID, CombatDisplay> entry : displays.entrySet()) {
            assertThat(afterReconnect.preferences(entry.getKey()).combatDisplay())
                    .as("combat display %s must survive a reconnect", entry.getValue())
                    .contains(entry.getValue());
        }
    }

    @Test
    void language_isPersistedAsCanonicalLowerCaseCode(@TempDir Path tmp) throws IOException {
        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();
        new DefaultPlayerPreferencesService(data).setLanguage(ALICE, PlayerLanguage.DE);
        data.flushIfDirty();

        String raw = Files.readString(tmp.resolve("data/settings.yml"));
        assertThat(raw).contains("language: de");
        assertThat(raw).doesNotContain("language: DE");
    }

    @Test
    void malformedAndUnknownStoredValues_areDiscardedAndNotMigrated(@TempDir Path tmp)
            throws IOException {
        Path file = tmp.resolve("data/settings.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, ALICE + ":\n"
                + "  click-through: false\n"
                + "  language: fr\n"
                + "  combat-display: LEGACY_ORB\n"
                + "  effects-particle: NOT_A_PARTICLE\n");

        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();

        PlayerPreferences stored = data.get().get(ALICE);
        assertThat(stored).isNotNull();
        assertThat(stored.clickThrough()).contains(false);
        assertThat(stored.language()).isEmpty();
        assertThat(stored.combatDisplay()).isEmpty();
        assertThat(stored.effectsParticle()).isEmpty();

        // Reading the file must not repair or rewrite the malformed values.
        assertThat(Files.readString(file)).contains("LEGACY_ORB", "NOT_A_PARTICLE");
    }

    @Test
    void removedGlowPreference_isIgnoredAndDroppedOnSave(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("data/settings.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, ALICE + ":\n"
                + "  language: en\n"
                + "  click-through: false\n"
                + "  glow-enabled: true\n");

        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();
        DefaultPlayerPreferencesService service = new DefaultPlayerPreferencesService(data);

        assertThat(service.preferences(ALICE).language()).contains(PlayerLanguage.EN);
        assertThat(service.preferences(ALICE).clickThrough()).contains(false);
        service.setEffectsParticle(ALICE, Particle.HEART);
        data.flushIfDirty();

        assertThat(Files.readString(file)).doesNotContain("glow-enabled");
        PlayerPreferencesData reloaded = new PlayerPreferencesData(tmp);
        reloaded.load();
        assertThat(reloaded.get().get(ALICE)).isEqualTo(service.preferences(ALICE));
    }

    @Test
    void legacyTaggedCombatDisplayFile_isAbandonedNotMigrated(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("data/settings.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, ALICE + ":\n"
                + "  click-through: false\n"
                + "  combat-display: !!de.kreiscraft.modules.settingsgui.CombatDisplay 'CHAT'\n");

        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        // Must not throw: recovery of legacy !!CombatDisplay data is explicitly out of scope.
        data.load();

        assertThat(data.get()).isEmpty();
    }

    @Test
    void unknownPlayer_hasNoStoredPreferences(@TempDir Path tmp) throws IOException {
        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();

        assertThat(data.get().get(BOB)).isNull();
    }

    @Test
    void existingFileWithoutTpsBarPreference_keepsItAbsentWithoutRewriting(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("data/settings.yml");
        Files.createDirectories(file.getParent());
        String original = ALICE + ":\n  language: en\n  click-through: false\n";
        Files.writeString(file, original);
        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();
        DefaultPlayerPreferencesService service = new DefaultPlayerPreferencesService(data);

        assertThat(service.preferences(ALICE).tpsBarEnabled()).isEmpty();
        data.flushIfDirty();
        assertThat(Files.readString(file)).isEqualTo(original);
        service.setEffectsEnabled(ALICE, true);
        data.flushIfDirty();
        assertThat(Files.readString(file)).doesNotContain("tps-bar-enabled");
    }

    @Test
    void turningTpsBarOff_overwritesStoredOnState(@TempDir Path tmp) throws IOException {
        PlayerPreferencesData data = new PlayerPreferencesData(tmp);
        data.load();
        DefaultPlayerPreferencesService service = new DefaultPlayerPreferencesService(data);
        service.setTpsBarEnabled(ALICE, true);
        data.flushIfDirty();
        service.setTpsBarEnabled(ALICE, false);
        data.flushIfDirty();

        PlayerPreferencesData reloaded = new PlayerPreferencesData(tmp);
        reloaded.load();
        assertThat(reloaded.get().get(ALICE).tpsBarEnabled()).contains(false);
        assertThat(Files.readString(tmp.resolve("data/settings.yml"))).contains("tps-bar-enabled: false");
    }

    @Test
    void invalidStoredLanguage_warnsAndLoadsAsAbsent(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("data/settings.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, ALICE + ":\n  language: fr\n");

        Logger logger = Logger.getLogger(PlayerPreferencesData.class.getName());
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
                // no-op
            }

            @Override
            public void close() {
                // no-op
            }
        };
        logger.addHandler(handler);
        try {
            PlayerPreferencesData data = new PlayerPreferencesData(tmp);
            data.load();

            assertThat(data.get().get(ALICE).language())
                    .as("an invalid stored language must be treated as absent so rendering falls back")
                    .isEmpty();
        } finally {
            logger.removeHandler(handler);
        }

        assertThat(records)
                .anyMatch(record -> record.getLevel() == Level.WARNING
                        && record.getMessage().contains("invalid stored language"));
    }
}
