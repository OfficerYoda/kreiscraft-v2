package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OfflineAdvancementFilesTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);

    @TempDir
    Path dir;

    private Path file(UUID uuid) {
        return dir.resolve(uuid + ".json");
    }

    @Test
    void deletesEveryPlayerFile() throws Exception {
        Files.writeString(file(ALICE), "{}");
        Files.writeString(file(BOB), "{}");

        OfflineStatsFiles.Result result = OfflineAdvancementFiles.deleteAll(dir, Set.of());

        assertThat(result.rewritten()).isEqualTo(2);
        assertThat(result.failed()).isEmpty();
        assertThat(file(ALICE)).doesNotExist();
        assertThat(file(BOB)).doesNotExist();
    }

    @Test
    void leavesSkippedPlayersAndOtherFilesAlone() throws Exception {
        Files.writeString(file(ALICE), "{}");
        Files.writeString(file(BOB), "{}");
        Files.writeString(dir.resolve("notes.json"), "{}");

        OfflineAdvancementFiles.deleteAll(dir, Set.of(BOB));

        assertThat(file(ALICE)).doesNotExist();
        assertThat(file(BOB)).exists();
        assertThat(dir.resolve("notes.json")).exists();
    }

    @Test
    void aMissingDirectoryIsNothingToDo() {
        OfflineStatsFiles.Result result = OfflineAdvancementFiles.deleteAll(dir.resolve("missing"), Set.of());

        assertThat(result.rewritten()).isZero();
        assertThat(result.failed()).isEmpty();
    }

    @Test
    void aFileThatCannotBeDeletedIsReportedAndTheRestStillDeleted() throws Exception {
        Files.createDirectory(file(ALICE));
        Files.writeString(file(ALICE).resolve("inside"), "x");
        Files.writeString(file(BOB), "{}");

        OfflineStatsFiles.Result result = OfflineAdvancementFiles.deleteAll(dir, Set.of());

        assertThat(result.rewritten()).isEqualTo(1);
        assertThat(result.failed()).containsExactly(ALICE);
        assertThat(file(BOB)).doesNotExist();
    }

    @Test
    void locatesThePlayersAdvancementsFolderOfTheNewWorldLayout() throws Exception {
        Path world = Files.createDirectories(dir.resolve("world"));
        Files.createDirectories(world.resolve("players/advancements"));
        Files.createDirectories(world.resolve("advancements"));

        assertThat(OfflineAdvancementFiles.locate(List.of(world))).isEqualTo(world.resolve("players/advancements"));
    }

    @Test
    void fallsBackToTheOldAdvancementsFolder() throws Exception {
        Path world = Files.createDirectories(dir.resolve("world"));
        Files.createDirectories(world.resolve("advancements"));

        assertThat(OfflineAdvancementFiles.locate(List.of(world))).isEqualTo(world.resolve("advancements"));
    }

    @Test
    void whenNothingExistsTheNewLayoutOfTheFirstCandidateIsReturned() {
        Path first = dir.resolve("first");

        assertThat(OfflineAdvancementFiles.locate(List.of(first, dir.resolve("second"))))
                .isEqualTo(first.resolve("players/advancements"));
    }
}
