package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OfflineStatsFilesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final String FILLED = """
            {"stats":{"minecraft:mined":{"minecraft:stone":40},"minecraft:custom":{"minecraft:deaths":3}},
            "DataVersion":4325}""";

    @TempDir
    Path dir;

    private Path file(UUID uuid) {
        return dir.resolve(uuid + ".json");
    }

    private JsonNode read(UUID uuid) throws Exception {
        return JSON.readTree(Files.readString(file(uuid)));
    }

    @Test
    void replacesTheStatisticsWithAnEmptyDocumentAndKeepsTheDataVersion() throws Exception {
        Files.writeString(file(ALICE), FILLED);

        OfflineStatsFiles.Result result = OfflineStatsFiles.rewriteEmpty(dir, Set.of(), 9999);

        assertThat(result.rewritten()).isEqualTo(1);
        assertThat(result.failed()).isEmpty();
        JsonNode document = read(ALICE);
        assertThat(document.get("stats").isObject()).isTrue();
        assertThat(document.get("stats")).isEmpty();
        assertThat(document.get("DataVersion").asInt()).isEqualTo(4325);
        assertThat(document).hasSize(2);
    }

    @Test
    void rewritesEveryPlayerFile() throws Exception {
        Files.writeString(file(ALICE), FILLED);
        Files.writeString(file(BOB), FILLED.replace("4325", "4400"));

        OfflineStatsFiles.Result result = OfflineStatsFiles.rewriteEmpty(dir, Set.of(), 9999);

        assertThat(result.rewritten()).isEqualTo(2);
        assertThat(read(ALICE).get("DataVersion").asInt()).isEqualTo(4325);
        assertThat(read(BOB).get("DataVersion").asInt()).isEqualTo(4400);
        assertThat(read(BOB).get("stats")).isEmpty();
    }

    @Test
    void leavesTheFilesOfSkippedPlayersUntouched() throws Exception {
        Files.writeString(file(ALICE), FILLED);
        Files.writeString(file(BOB), FILLED);

        OfflineStatsFiles.Result result = OfflineStatsFiles.rewriteEmpty(dir, Set.of(BOB), 9999);

        assertThat(result.rewritten()).isEqualTo(1);
        assertThat(Files.readString(file(BOB))).isEqualTo(FILLED);
        assertThat(read(ALICE).get("stats")).isEmpty();
    }

    @Test
    void anUnreadableFileIsReplacedUsingTheCurrentDataVersion() throws Exception {
        Files.writeString(file(ALICE), "{not json");

        OfflineStatsFiles.Result result = OfflineStatsFiles.rewriteEmpty(dir, Set.of(), 9999);

        assertThat(result.rewritten()).isEqualTo(1);
        assertThat(read(ALICE).get("DataVersion").asInt()).isEqualTo(9999);
        assertThat(read(ALICE).get("stats")).isEmpty();
    }

    @Test
    void aFileWithoutDataVersionGetsTheCurrentOne() throws Exception {
        Files.writeString(file(ALICE), "{\"stats\":{\"minecraft:custom\":{\"minecraft:jump\":1}}}");

        OfflineStatsFiles.rewriteEmpty(dir, Set.of(), 9999);

        assertThat(read(ALICE).get("DataVersion").asInt()).isEqualTo(9999);
    }

    @Test
    void ignoresFilesThatAreNotPlayerStatsAndLeavesNothingBehind() throws Exception {
        Files.writeString(file(ALICE), FILLED);
        Files.writeString(dir.resolve("notes.json"), "{}");
        Files.writeString(dir.resolve("readme.txt"), "hello");

        OfflineStatsFiles.Result result = OfflineStatsFiles.rewriteEmpty(dir, Set.of(), 9999);

        assertThat(result.rewritten()).isEqualTo(1);
        assertThat(Files.readString(dir.resolve("notes.json"))).isEqualTo("{}");
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.map(p -> p.getFileName().toString()))
                    .containsExactlyInAnyOrder(ALICE + ".json", "notes.json", "readme.txt");
        }
    }

    @Test
    void aMissingDirectoryIsNothingToDo() {
        OfflineStatsFiles.Result result = OfflineStatsFiles.rewriteEmpty(dir.resolve("missing"), Set.of(), 9999);

        assertThat(result.rewritten()).isZero();
        assertThat(result.failed()).isEmpty();
    }

    @Test
    void aFileThatCannotBeReplacedIsReportedAndTheRestStillRewritten() throws Exception {
        Files.createDirectory(file(ALICE));
        Files.writeString(file(ALICE).resolve("inside"), "x");
        Files.writeString(file(BOB), FILLED);

        OfflineStatsFiles.Result result = OfflineStatsFiles.rewriteEmpty(dir, Set.of(), 9999);

        assertThat(result.rewritten()).isEqualTo(1);
        assertThat(result.failed()).containsExactly(ALICE);
        assertThat(read(BOB).get("stats")).isEmpty();
    }

    @Test
    void locatesThePlayersStatsFolderOfTheNewWorldLayout() throws Exception {
        Path world = Files.createDirectories(dir.resolve("world"));
        Files.createDirectories(world.resolve("players/stats"));
        Files.createDirectories(world.resolve("stats"));

        assertThat(OfflineStatsFiles.locate(List.of(world))).isEqualTo(world.resolve("players/stats"));
    }

    @Test
    void fallsBackToTheOldStatsFolder() throws Exception {
        Path world = Files.createDirectories(dir.resolve("world"));
        Files.createDirectories(world.resolve("stats"));

        assertThat(OfflineStatsFiles.locate(List.of(world))).isEqualTo(world.resolve("stats"));
    }

    @Test
    void triesEveryWorldFolderCandidateInOrder() throws Exception {
        Path first = Files.createDirectories(dir.resolve("first"));
        Path second = Files.createDirectories(dir.resolve("second"));
        Files.createDirectories(second.resolve("players/stats"));

        assertThat(OfflineStatsFiles.locate(List.of(first, second))).isEqualTo(second.resolve("players/stats"));
    }

    @Test
    void whenNothingExistsTheNewLayoutOfTheFirstCandidateIsReturned() {
        Path first = dir.resolve("first");

        assertThat(OfflineStatsFiles.locate(List.of(first, dir.resolve("second"))))
                .isEqualTo(first.resolve("players/stats"));
    }

    @Test
    void readsAllTrackedCategoriesAndRenamedCustomKeysFromJson() throws Exception {
        Files.writeString(file(ALICE), """
                {
                  "stats": {
                    "minecraft:custom": {
                      "minecraft:play_time": 72000,
                      "minecraft:deaths": 3,
                      "minecraft:drop": 14,
                      "minecraft:open_chest": 22,
                      "minecraft:enchant_item": 5,
                      "minecraft:walk_one_cm": 5000,
                      "minecraft:ignored_custom": 999
                    },
                    "minecraft:mined": {
                      "minecraft:stone": 40,
                      "minecraft:oak_log": 6
                    },
                    "minecraft:used": {
                      "minecraft:cobblestone": 30,
                      "minecraft:totem_of_undying": 1
                    },
                    "minecraft:crafted": {
                      "minecraft:stick": 8,
                      "minecraft:removed_legacy_item": 99
                    },
                    "minecraft:picked_up": {
                      "minecraft:dirt": 12,
                      "minecraft:removed_legacy_item": 50
                    },
                    "minecraft:killed": {
                      "minecraft:zombie": 7
                    }
                  },
                  "DataVersion": 4325
                }
                """);

        RawStats raw = OfflineStatsFiles.read(dir, ALICE, Set.of("minecraft:stick", "minecraft:dirt"));

        assertThat(raw.counter(VanillaStat.PLAY_ONE_MINUTE)).isEqualTo(72_000L);
        assertThat(raw.counter(VanillaStat.DEATHS)).isEqualTo(3L);
        assertThat(raw.counter(VanillaStat.DROP_COUNT)).isEqualTo(14L);
        assertThat(raw.counter(VanillaStat.CHEST_OPENED)).isEqualTo(22L);
        assertThat(raw.counter(VanillaStat.ITEM_ENCHANTED)).isEqualTo(5L);
        assertThat(raw.counter(VanillaStat.WALK_ONE_CM)).isEqualTo(5_000L);
        assertThat(raw.mined()).containsEntry("minecraft:stone", 40L).containsEntry("minecraft:oak_log", 6L);
        assertThat(raw.used()).containsEntry("minecraft:cobblestone", 30L)
                .containsEntry("minecraft:totem_of_undying", 1L);
        assertThat(raw.crafted()).containsOnly(Map.entry("minecraft:stick", 8L));
        assertThat(raw.pickedUp()).containsOnly(Map.entry("minecraft:dirt", 12L));
        assertThat(raw.killed()).containsOnly(Map.entry("minecraft:zombie", 7L));
    }

    @Test
    void missingStatsFileReadsAsEmpty() throws Exception {
        RawStats raw = OfflineStatsFiles.read(dir, ALICE, Set.of());

        assertThat(raw.counters()).isEmpty();
        assertThat(raw.mined()).isEmpty();
        assertThat(raw.used()).isEmpty();
        assertThat(raw.crafted()).isEmpty();
        assertThat(raw.pickedUp()).isEmpty();
        assertThat(raw.killed()).isEmpty();
    }

    @Test
    void corruptStatsFileThrowsIOException() throws Exception {
        Files.writeString(file(ALICE), "{not valid json");

        assertThatThrownBy(() -> OfflineStatsFiles.read(dir, ALICE, Set.of())).isInstanceOf(IOException.class);
    }

    @Test
    void nonObjectStatsFieldThrowsIOException() throws Exception {
        Files.writeString(file(ALICE), "{\"stats\":[]}");

        assertThatThrownBy(() -> OfflineStatsFiles.read(dir, ALICE, Set.of())).isInstanceOf(IOException.class);
    }
}
