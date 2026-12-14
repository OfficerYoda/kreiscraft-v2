package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.testsupport.OpenApiContract;
import io.javalin.Javalin;
import io.javalin.json.JavalinJackson;
import io.javalin.testtools.JavalinTest;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsEventRoutesTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final long T0 = 1_700_000_000_000L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path dir;

    private StatsStore store;
    private EventLog log;
    private final StatsSnapshotHolder snapshots = new StatsSnapshotHolder();

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        store.recordJoin(ALICE, "Alice", 1L);
        store.recordJoin(BOB, "Bob", 1L);
        log = new EventLog(store, Set.of());
        snapshots.publish(StatsSnapshot.build(List.of(), Set.of()));
        log.append(new NewActivityEvent(ActivityEvent.DEATH, T0, ALICE, null, "was blown up by Creeper",
                new EventData("entity_explosion", "Creeper", null, null)));
        log.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 1, BOB, ALICE, "slew Alice with their bare hands",
                new EventData(null, null, "their bare hands", null)));
        log.append(new NewActivityEvent(ActivityEvent.ADVANCEMENT, T0 + 2, BOB, null,
                "has completed the challenge Overkill", new EventData(null, null, null,
                        new ActivityEvent.Advancement("nether/overkill", "Overkill", "challenge"))));
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private Javalin app(Supplier<EventLog> log) {
        Javalin app = Javalin.create(cfg -> cfg.jsonMapper(new JavalinJackson(new ObjectMapper(), true)));
        StatsEventRoutes.register(app, snapshots, log);
        return app;
    }

    @FunctionalInterface
    private interface Check {
        void accept(okhttp3.Response response, String body) throws Exception;
    }

    private void get(String path, Check check) {
        JavalinTest.test(app(() -> log), (server, client) -> {
            try (var response = client.get(path)) {
                check.accept(response, response.body().string());
            }
        });
    }

    private void assertInvalid(String query) {
        get("/records/feed" + query, (response, body) -> {
            assertThat(response.code()).as(query).isEqualTo(400);
            assertThat(body).as(query).isEqualTo("{\"error\":\"invalid_query\"}");
        });
    }

    @Test
    void answers503WhileTheFeatureIsUnavailable() {
        JavalinTest.test(app(() -> null), (server, client) -> {
            var response = client.get("/records/feed");

            assertThat(response.code()).isEqualTo(503);
            assertThat(response.body().string()).isEqualTo("{\"error\":\"stats_unavailable\"}");
        });
    }

    @Test
    void answers503UntilTheFirstSweepHasPublishedASnapshot() {
        snapshots.clear();

        get("/records/feed", (response, body) -> {
            assertThat(response.code()).isEqualTo(503);
            assertThat(body).isEqualTo("{\"error\":\"stats_unavailable\"}");
            assertThat(OpenApiContract.violations("StatsUnavailableError", body)).isEmpty();
        });
    }

    @Test
    void servesTheFeedNewestFirstAndMatchesTheContract() {
        get("/records/feed", (response, body) -> {
            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header("Cache-Control")).isEqualTo("public, max-age=5");
            assertThat(OpenApiContract.violations("ActivityEventPage", body)).isEmpty();
            JsonNode page = MAPPER.readTree(body);
            assertThat(page.get("events")).hasSize(3);
            assertThat(page.get("events").get(0).get("type").asText()).isEqualTo("advancement");
            assertThat(page.get("events").get(0).get("advancement").get("frame").asText()).isEqualTo("challenge");
            assertThat(page.get("events").get(2).has("victim")).isFalse();
            assertThat(page.get("events").get(2).get("killerName").asText()).isEqualTo("Creeper");
            assertThat(page.get("nextCursor").isNull()).isTrue();
        });
    }

    @Test
    void pagesThroughTheFeedWithTheCursorAndLimit() {
        get("/records/feed?limit=2", (response, body) -> {
            JsonNode first = MAPPER.readTree(body);
            assertThat(OpenApiContract.violations("ActivityEventPage", body)).isEmpty();
            assertThat(first.get("events")).hasSize(2);
            String cursor = first.get("nextCursor").asText();

            get("/records/feed?limit=2&before=" + cursor, (r2, b2) -> {
                JsonNode second = MAPPER.readTree(b2);
                assertThat(OpenApiContract.violations("ActivityEventPage", b2)).isEmpty();
                assertThat(second.get("events")).hasSize(1);
                assertThat(second.get("events").get(0).get("type").asText()).isEqualTo("death");
                assertThat(second.get("nextCursor").isNull()).isTrue();
            });
        });
    }

    @Test
    void aVictimsPlayerIdFindsThePvpKillThatKilledThem() {
        get("/records/feed?type=pvp_kill&playerId=" + ALICE, (response, body) -> {
            JsonNode events = MAPPER.readTree(body).get("events");
            assertThat(OpenApiContract.violations("ActivityEventPage", body)).isEmpty();
            assertThat(events).hasSize(1);
            assertThat(events.get(0).get("playerName").asText()).isEqualTo("Bob");
            assertThat(events.get(0).get("victim").get("playerName").asText()).isEqualTo("Alice");
            assertThat(events.get(0).get("weapon").asText()).isEqualTo("their bare hands");
        });
    }

    @Test
    void invalidQueriesAre400() {
        assertInvalid("?limit=0");
        assertInvalid("?limit=101");
        assertInvalid("?limit=abc");
        assertInvalid("?limit=");
        assertInvalid("?before=garbage");
        assertInvalid("?before=");
        assertInvalid("?playerId=not-a-uuid");
        assertInvalid("?playerId=1-1-1-1-1");
        assertInvalid("?type=join");
        assertInvalid("?type=");
    }

    @Test
    void limitBoundsAreAccepted() {
        for (String limit : new String[] {"1", "100"}) {
            get("/records/feed?limit=" + limit, (response, body) -> assertThat(response.code()).isEqualTo(200));
        }
    }
}
