package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
}
