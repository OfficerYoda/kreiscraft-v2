package de.kreiscraft.modules.api.stats;

import de.kreiscraft.testsupport.MockScheduler;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.Javalin;
import io.javalin.json.JavalinJackson;
import io.javalin.testtools.JavalinTest;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Hidden, banned and excluded players across the HTTP endpoints, from the service down. */
class StatsEligibilityRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final UUID CAROL = new UUID(0, 3);
    private static final UUID DAVE = new UUID(0, 4);

    @TempDir
    Path dir;

    private final MockScheduler scheduler = new MockScheduler();
    private StatsStore store;
    private StatsService service;
    private StatsSnapshotHolder holder;

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        holder = new StatsSnapshotHolder();
        service = new StatsService(store, holder, Set.of(DAVE), Runnable::run, Clock.systemUTC(),
                Logger.getLogger("test"), scheduler, StatsService.DEFAULT_REBUILD_DELAY);
        service.initialize(Set.of());
        service.playersRefreshed(List.of(refresh(ALICE, "Alice", 10), refresh(BOB, "Bob", 40),
                refresh(CAROL, "Carol", 20), refresh(DAVE, "Dave", 30)));
        service.sweepFinished();
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private static PlayerRefresh refresh(UUID uuid, String name, double deaths) {
        return new PlayerRefresh(uuid, name, 1_000L, 2_000L, StatsReading.of(Map.of(StatKeys.DEATHS, deaths)));
    }

    private JsonNode get(String path, int expectedStatus) throws Exception {
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
        JsonNode[] body = new JsonNode[1];
        Javalin app = Javalin.create(cfg -> cfg.jsonMapper(new JavalinJackson(new ObjectMapper(), true)));
        StatsRoutes.register(app, holder);
        StatsOverviewRoutes.register(app, holder, () -> 4);
        JavalinTest.test(app, (server, client) -> {
            var response = client.get(path);
            assertThat(response.code()).isEqualTo(expectedStatus);
            body[0] = JSON.readTree(response.body().string());
        });
        return body[0];
    }

    @Test
    void aHiddenBannedOrExcludedPlayerIsGoneFromRosterBoardsTotalsAndProfileAndRanksCloseUp() throws Exception {
        JsonNode before = get("/records/overview", 200);
        assertThat(before.at("/playerCount").asInt()).isEqualTo(3);
        assertThat(before.at("/totals/deaths").asDouble()).isEqualTo(70);

        service.setHidden("Bob", true, result -> {
        });
        service.bannedPlayers(Set.of(CAROL));

        JsonNode roster = get("/records/players", 200);
        assertThat(roster).hasSize(1);
        assertThat(roster.get(0).at("/name").asText()).isEqualTo("Alice");
        JsonNode overview = get("/records/overview", 200);
        assertThat(overview.at("/playerCount").asInt()).isEqualTo(1);
        assertThat(overview.at("/totals/deaths").asDouble()).isEqualTo(10);
        assertThat(overview.at("/leaderboards/deaths")).hasSize(1);
        assertThat(overview.at("/leaderboards/deaths/0/playerName").asText()).isEqualTo("Alice");
        assertThat(overview.at("/leaderboards/deaths/0/rank").asInt()).isEqualTo(1);
        for (String gone : List.of("Bob", "Carol", "Dave", BOB.toString(), CAROL.toString(), DAVE.toString())) {
            get("/records/players/" + gone, 404);
        }
        JsonNode alice = get("/records/players/Alice", 200);
        assertThat(alice.at("/ranks/deaths").asInt()).isEqualTo(1);
        assertThat(alice.at("/playerCount").asInt()).isEqualTo(1);
    }

    @Test
    void unhideAndUnbanRestoreEveryoneOnTheNextSnapshot() throws Exception {
        service.setHidden("Bob", true, result -> {
        });
        service.bannedPlayers(Set.of(CAROL));

        service.setHidden("Bob", false, result -> {
        });
        service.bannedPlayers(Set.of());

        assertThat(get("/records/players", 200)).hasSize(3);
        JsonNode bob = get("/records/players/Bob", 200);
        assertThat(bob.at("/ranks/deaths").asInt()).isEqualTo(1);
        assertThat(get("/records/players/Alice", 200).at("/ranks/deaths").asInt()).isEqualTo(3);
        get("/records/players/Dave", 404);
    }
}
