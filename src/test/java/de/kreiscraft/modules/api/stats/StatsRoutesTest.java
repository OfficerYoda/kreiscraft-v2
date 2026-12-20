package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.testsupport.OpenApiContract;
import io.javalin.Javalin;
import io.javalin.json.JavalinJackson;
import io.javalin.testtools.JavalinTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StatsRoutesTest {

    private static StoredPlayer player(int n, String name, Long lastSeen, double playtime, double deaths) {
        return new StoredPlayer(new UUID(0, n), name, 1_000L, lastSeen, false,
                Map.of(StatKeys.PLAYTIME_SECONDS, playtime, StatKeys.DEATHS, deaths), Map.of(), Map.of());
    }

    private static Javalin app(StatsSnapshotHolder holder) {
        Javalin app = Javalin.create(
                cfg -> cfg.jsonMapper(new JavalinJackson(new com.fasterxml.jackson.databind.ObjectMapper(), true)));
        StatsRoutes.register(app, holder);
        return app;
    }

    @Test
    void contractHelperRejectsABodyThatBreaksTheSchema() {
        assertThat(OpenApiContract.arrayViolations("PlayerSummary", "[{\"uuid\":\"nope\"}]")).isNotEmpty();
    }

    @Test
    void contractHelperChecksFormatsAndNullability() {
        String valid = "{\"uuid\":\"00000000-0000-0000-0000-000000000001\",\"name\":\"A\",\"online\":false,"
                + "\"lastSeenAt\":%s,\"playtimeSeconds\":1,\"deaths\":0}";

        assertThat(OpenApiContract.violations("PlayerSummary", valid.formatted("null"))).isEmpty();
        assertThat(OpenApiContract.violations("PlayerSummary", valid.formatted("\"2026-12-14T10:00:00Z\""))).isEmpty();
        assertThat(OpenApiContract.violations("PlayerSummary", valid.formatted("\"yesterday\""))).isNotEmpty();
        assertThat(OpenApiContract.violations("PlayerSummary", valid.formatted("5"))).isNotEmpty();
    }

    @Test
    void playersAnswers503WhileNotReady() {
        JavalinTest.test(app(new StatsSnapshotHolder()), (server, client) -> {
            var response = client.get("/records/players");

            assertThat(response.code()).isEqualTo(503);
            assertThat(response.body().string()).isEqualTo("{\"error\":\"stats_unavailable\"}");
        });
    }

    @Test
    void playersListsSummariesSortedByNameAndMatchesTheContract() {
        var holder = new StatsSnapshotHolder();
        holder.publish(StatsSnapshot.build(List.of(
                player(2, "Bob", null, 10, 0),
                player(1, "Alice", 1_700_000_000_000L, 3600, 4)), Set.of()));

        JavalinTest.test(app(holder), (server, client) -> {
            var response = client.get("/records/players");
            String body = response.body().string();

            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header("Cache-Control")).isEqualTo("public, max-age=30");
            assertThat(OpenApiContract.arrayViolations("PlayerSummary", body)).isEmpty();
            assertThat(body).contains("\"name\":\"Alice\"").contains("\"lastSeenAt\":\"2023-11-14T22:13:20Z\"")
                    .contains("\"playtimeSeconds\":3600").contains("\"deaths\":4");
            assertThat(body.indexOf("Alice")).isLessThan(body.indexOf("Bob"));
            assertThat(body).contains("\"online\":true").contains("\"lastSeenAt\":null");
        });
    }

    @Test
    void anEmptyRosterIsAnEmptyArray() {
        var holder = new StatsSnapshotHolder();
        holder.publish(StatsSnapshot.build(List.of(), Set.of()));

        JavalinTest.test(app(holder), (server, client) -> {
            var response = client.get("/records/players");

            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body().string()).isEqualTo("[]");
        });
    }

    private static final String ALICE_ID = "00000000-0000-0000-0000-000000000001";

    private static StatsSnapshotHolder readyHolder() {
        var holder = new StatsSnapshotHolder();
        var alice = new StoredPlayer(new UUID(0, 1), "Alice", 1_700_000_000_000L, 1_700_000_100_000L, false,
                Map.of(StatKeys.PLAYTIME_SECONDS, 3600.0, StatKeys.DEATHS, 4.0, StatKeys.DISTANCE_BLOCKS, 30.5),
                Map.of("walk", 30.0, "swim", 0.5),
                Map.of("mined", List.of(new Tally("minecraft:deepslate", "Deepslate", 12))));
        holder.publish(StatsSnapshot.build(List.of(alice, player(2, "Bob", null, 10, 0), player(3, "Hidden", 1L, 1, 1)),
                Set.of(new UUID(0, 3))));
        return holder;
    }

    @Test
    void playerProfileByUuidMatchesTheContract() {
        JavalinTest.test(app(readyHolder()), (server, client) -> {
            var response = client.get("/records/players/" + ALICE_ID);
            String body = response.body().string();

            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header("Cache-Control")).isEqualTo("public, max-age=30");
            assertThat(OpenApiContract.violations("PlayerStats", body)).isEmpty();
            assertThat(body).contains("\"name\":\"Alice\"").contains("\"playerCount\":2")
                    .contains("\"id\":\"minecraft:deepslate\"").contains("\"fall\":0");
        });
    }

    @Test
    void playerProfileByUsernameIgnoresCase() {
        JavalinTest.test(app(readyHolder()), (server, client) -> {
            var response = client.get("/records/players/aLiCe");
            String body = response.body().string();

            assertThat(response.code()).isEqualTo(200);
            assertThat(OpenApiContract.violations("PlayerStats", body)).isEmpty();
            assertThat(body).contains("\"uuid\":\"" + ALICE_ID + "\"");
        });
    }

    @Test
    void anOnlinePlayerWithNoStoredStatsStillMatchesTheContract() {
        JavalinTest.test(app(readyHolder()), (server, client) -> {
            var response = client.get("/records/players/Bob");

            assertThat(response.code()).isEqualTo(200);
            assertThat(OpenApiContract.violations("PlayerStats", response.body().string())).isEmpty();
        });
    }

    @Test
    void anInvalidSegmentIs400() {
        JavalinTest.test(app(readyHolder()), (server, client) -> {
            for (String segment : List.of("not%20a%20name", "a".repeat(17), "1-2-3", "%C2%A7bold")) {
                var response = client.get("/records/players/" + segment);

                assertThat(response.code()).as(segment).isEqualTo(400);
                assertThat(response.body().string()).isEqualTo("{\"error\":\"invalid_name\"}");
                assertThat(response.header("Cache-Control")).isNull();
            }
        });
    }

    @Test
    void anUnknownHiddenOrExcludedPlayerIs404() {
        JavalinTest.test(app(readyHolder()), (server, client) -> {
            for (String segment : List.of("Nobody", "Hidden", "00000000-0000-0000-0000-000000000003",
                    "00000000-0000-0000-0000-0000000000ff")) {
                var response = client.get("/records/players/" + segment);

                assertThat(response.code()).as(segment).isEqualTo(404);
                assertThat(response.body().string()).isEqualTo("{\"error\":\"unknown_player\"}");
            }
        });
    }

    @Test
    void offlineListsOnlyOfflinePlayersSortedByNameAndMatchesTheContract() {
        var holder = new StatsSnapshotHolder();
        holder.publish(StatsSnapshot.build(List.of(
                player(3, "Online", null, 10, 0),
                player(2, "Zed", 1_700_000_000_000L, 5, 1),
                player(1, "alice", 1_700_000_100_000L, 3600, 4),
                player(4, "Hidden", 1L, 1, 1)), Set.of(new UUID(0, 4))));

        JavalinTest.test(app(holder), (server, client) -> {
            var response = client.get("/records/offline");
            String body = response.body().string();

            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header("Cache-Control")).isEqualTo("public, max-age=30");
            assertThat(OpenApiContract.arrayViolations("PlayerSummary", body)).isEmpty();
            assertThat(body).contains("\"name\":\"alice\"").contains("\"name\":\"Zed\"")
                    .doesNotContain("Online").doesNotContain("Hidden").doesNotContain("\"online\":true");
            assertThat(body.indexOf("alice")).isLessThan(body.indexOf("Zed"));
        });
    }

    @Test
    void offlineIsAnEmptyArrayWhenEveryoneIsOnline() {
        var holder = new StatsSnapshotHolder();
        holder.publish(StatsSnapshot.build(List.of(player(1, "Alice", null, 1, 0)), Set.of()));

        JavalinTest.test(app(holder), (server, client) -> {
            var response = client.get("/records/offline");

            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body().string()).isEqualTo("[]");
        });
    }

    @Test
    void offlineAnswers503WhileNotReady() {
        JavalinTest.test(app(new StatsSnapshotHolder()), (server, client) -> {
            var response = client.get("/records/offline");

            assertThat(response.code()).isEqualTo(503);
            assertThat(response.body().string()).isEqualTo("{\"error\":\"stats_unavailable\"}");
        });
    }

    @Test
    void theOldStatsPathsAre404() {
        JavalinTest.test(app(readyHolder()), (server, client) -> {
            for (String path : List.of("/stats/players", "/stats/players/Alice", "/stats/overview",
                    "/stats/events")) {
                assertThat(client.get(path).code()).as(path).isEqualTo(404);
            }
        });
    }

    @Test
    void playerProfileAnswers503WhileNotReady() {
        JavalinTest.test(app(new StatsSnapshotHolder()), (server, client) -> {
            var response = client.get("/records/players/Alice");

            assertThat(response.code()).isEqualTo(503);
            assertThat(response.body().string()).isEqualTo("{\"error\":\"stats_unavailable\"}");
        });
    }

    @Test
    void playersAndOfflineJsonAreCachedPerSnapshotInstance() throws Exception {
        ObjectMapper mapper = spy(new ObjectMapper());
        var holder = new StatsSnapshotHolder();
        holder.publish(StatsSnapshot.build(List.of(
                player(1, "Alice", 1_700_000_000_000L, 60, 1),
                player(2, "Bob", null, 10, 0)), Set.of()));
        Javalin app = Javalin.create(cfg -> cfg.jsonMapper(new JavalinJackson(mapper, true)));
        StatsRoutes.register(app, holder);

        JavalinTest.test(app, (server, client) -> {
            String first = client.get("/records/players").body().string();
            var secondResp = client.get("/records/players");
            assertThat(secondResp.body().string()).isEqualTo(first);
            assertThat(secondResp.header("Cache-Control")).isEqualTo("public, max-age=30");
            assertThat(secondResp.header("Content-Type")).startsWith("application/json");

            String offline1 = client.get("/records/offline").body().string();
            String offline2 = client.get("/records/offline").body().string();
            assertThat(offline2).isEqualTo(offline1);

            verify(mapper, times(2)).writeValueAsString(any());

            holder.publish(StatsSnapshot.build(List.of(player(1, "Alice", 1_700_000_000_000L, 120, 2)), Set.of()));
            assertThat(client.get("/records/players").body().string()).contains("\"playtimeSeconds\":120");
            verify(mapper, times(3)).writeValueAsString(any());
        });
    }
}
