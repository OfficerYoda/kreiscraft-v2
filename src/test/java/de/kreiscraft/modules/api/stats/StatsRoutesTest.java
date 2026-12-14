package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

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
            var response = client.get("/stats/players");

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
            var response = client.get("/stats/players");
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
            var response = client.get("/stats/players");

            assertThat(response.code()).isEqualTo(200);
            assertThat(response.body().string()).isEqualTo("[]");
        });
    }
}
