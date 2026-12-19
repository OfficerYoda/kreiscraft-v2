package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.testsupport.OpenApiContract;
import io.javalin.Javalin;
import io.javalin.json.JavalinJackson;
import io.javalin.testtools.JavalinTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class StatsOverviewRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> HEADLINE = List.of(StatKeys.PLAYTIME_SECONDS, StatKeys.DEATHS,
            StatKeys.BLOCKS_MINED, StatKeys.MOB_KILLS, StatKeys.DISTANCE_BLOCKS, StatKeys.TOTEMS_USED,
            StatKeys.DAMAGE_DEALT, StatKeys.MEALS_EATEN, StatKeys.PLAYER_KILLS, StatKeys.BLOCKS_PLACED,
            StatKeys.TREES_CHOPPED, StatKeys.SNEAK_SECONDS);

    private static StoredPlayer player(int n, String name, Map<String, Double> stats) {
        return new StoredPlayer(new UUID(0, n), name, 1_000L, 2_000L, false, stats, Map.of(), Map.of());
    }

    private static Javalin app(StatsSnapshotHolder holder, int online) {
        Javalin app = Javalin.create(
                cfg -> cfg.jsonMapper(new JavalinJackson(new ObjectMapper(), true)));
        StatsRoutes.register(app, holder);
        StatsOverviewRoutes.register(app, holder, () -> online);
        return app;
    }

    private static StatsSnapshotHolder holderOf(List<StoredPlayer> players, Set<UUID> excluded) {
        var holder = new StatsSnapshotHolder();
        holder.publish(StatsSnapshot.build(players, excluded));
        return holder;
    }

    @Test
    void answers503WhileNotReady() {
        JavalinTest.test(app(new StatsSnapshotHolder(), 0), (server, client) -> {
            var response = client.get("/records/overview");

            assertThat(response.code()).isEqualTo(503);
            assertThat(response.body().string()).isEqualTo("{\"error\":\"stats_unavailable\"}");
        });
    }

    @Test
    void matchesTheContractAndIsCachedForThirtySeconds() {
        var holder = holderOf(List.of(player(1, "Alice", Map.of(StatKeys.DEATHS, 4.0)), player(2, "Bob", Map.of())),
                Set.of());

        JavalinTest.test(app(holder, 1), (server, client) -> {
            var response = client.get("/records/overview");
            String body = response.body().string();

            assertThat(response.code()).isEqualTo(200);
            assertThat(response.header("Cache-Control")).isEqualTo("public, max-age=30");
            assertThat(OpenApiContract.violations("StatsOverview", body)).isEmpty();
        });
    }

    @Test
    void anEmptyRosterStillMatchesTheContract() {
        JavalinTest.test(app(holderOf(List.of(), Set.of()), 0), (server, client) -> {
            String body = client.get("/records/overview").body().string();

            assertThat(OpenApiContract.violations("StatsOverview", body)).isEmpty();
            JsonNode root = JSON.readTree(body);
            assertThat(root.get("playerCount").asInt()).isZero();
            assertThat(root.get("leaderboards").get("deaths")).isEmpty();
        });
    }

    @Test
    void reportsPlayerCountAndTheOnlineCountFromTheSupplier() {
        var holder = holderOf(List.of(player(1, "Alice", Map.of()), player(2, "Bob", Map.of()),
                player(3, "Hidden", Map.of())), Set.of(new UUID(0, 3)));

        JavalinTest.test(app(holder, 7), (server, client) -> {
            JsonNode root = JSON.readTree(client.get("/records/overview").body().string());

            assertThat(root.get("playerCount").asInt()).isEqualTo(2);
            assertThat(root.get("onlinePlayerCount").asInt()).isEqualTo(7);
        });
    }

    @Test
    void totalsSumEligiblePlayersOnly() {
        var holder = holderOf(List.of(
                player(1, "Alice", Map.of(StatKeys.PLAYTIME_SECONDS, 100.0, StatKeys.DEATHS, 1.0,
                        StatKeys.BLOCKS_MINED, 10.0, StatKeys.BLOCKS_PLACED, 5.0, StatKeys.DISTANCE_BLOCKS, 2.5,
                        StatKeys.DAMAGE_DEALT, 7.5, StatKeys.DAMAGE_TAKEN, 3.0, StatKeys.MOB_KILLS, 4.0)),
                player(2, "Bob", Map.of(StatKeys.PLAYTIME_SECONDS, 50.0, StatKeys.DEATHS, 2.0,
                        StatKeys.BLOCKS_MINED, 20.0, StatKeys.BLOCKS_PLACED, 6.0, StatKeys.DISTANCE_BLOCKS, 0.5,
                        StatKeys.DAMAGE_DEALT, 2.5, StatKeys.DAMAGE_TAKEN, 1.0, StatKeys.MOB_KILLS, 1.0)),
                player(3, "Hidden", Map.of(StatKeys.PLAYTIME_SECONDS, 9999.0))), Set.of(new UUID(0, 3)));

        JavalinTest.test(app(holder, 0), (server, client) -> {
            JsonNode totals = JSON.readTree(client.get("/records/overview").body().string()).get("totals");

            assertThat(totals.get("playtimeSeconds").asDouble()).isEqualTo(150.0);
            assertThat(totals.get("deaths").asDouble()).isEqualTo(3.0);
            assertThat(totals.get("blocksMined").asDouble()).isEqualTo(30.0);
            assertThat(totals.get("blocksPlaced").asDouble()).isEqualTo(11.0);
            assertThat(totals.get("distanceBlocks").asDouble()).isEqualTo(3.0);
            assertThat(totals.get("damageDealt").asDouble()).isEqualTo(10.0);
            assertThat(totals.get("damageTaken").asDouble()).isEqualTo(4.0);
            assertThat(totals.get("mobKills").asDouble()).isEqualTo(5.0);
            assertThat(totals).hasSize(8);
        });
    }

    @Test
    void hasABoardForEveryHeadlineKeyAndNoOther() {
        var holder = holderOf(List.of(player(1, "Alice", Map.of())), Set.of());

        JavalinTest.test(app(holder, 0), (server, client) -> {
            JsonNode boards = JSON.readTree(client.get("/records/overview").body().string()).get("leaderboards");

            List<String> keys = new ArrayList<>();
            boards.fieldNames().forEachRemaining(keys::add);
            assertThat(keys).containsExactlyInAnyOrderElementsOf(HEADLINE);
        });
    }

    @Test
    void ranksTiesTogetherAlphabeticallyAndPadsWithZeros() {
        var holder = holderOf(List.of(
                player(1, "Zed", Map.of(StatKeys.DEATHS, 5.0)),
                player(2, "amy", Map.of(StatKeys.DEATHS, 5.0)),
                player(3, "Bob", Map.of(StatKeys.DEATHS, 9.0)),
                player(4, "Cy", Map.of())), Set.of());

        JavalinTest.test(app(holder, 0), (server, client) -> {
            JsonNode deaths = JSON.readTree(client.get("/records/overview").body().string()).get("leaderboards")
                    .get("deaths");

            assertThat(entries(deaths)).containsExactly("1 Bob 9.0", "2 amy 5.0", "2 Zed 5.0", "4 Cy 0.0");
        });
    }

    @Test
    void listsOnlyTheFirstTenPlayers() {
        List<StoredPlayer> players = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            players.add(player(i, "P" + "%02d".formatted(i), Map.of(StatKeys.JUMPS, 1.0, StatKeys.DEATHS, (double) i)));
        }

        JavalinTest.test(app(holderOf(players, Set.of()), 0), (server, client) -> {
            String body = client.get("/records/overview").body().string();
            JsonNode deaths = JSON.readTree(body).get("leaderboards").get("deaths");

            assertThat(OpenApiContract.violations("StatsOverview", body)).isEmpty();
            assertThat(deaths).hasSize(10);
            assertThat(deaths.get(0).get("playerName").asText()).isEqualTo("P12");
            assertThat(deaths.get(9).get("playerName").asText()).isEqualTo("P03");
        });
    }

    @Test
    void aPlayersBoardRankAlwaysMatchesTheirProfileRank() {
        List<StoredPlayer> players = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            Map<String, Double> stats = new HashMap<>();
            for (String key : HEADLINE) {
                stats.put(key, (double) ((i * key.length()) % 4));
            }
            players.add(player(i, "Player" + (char) ('A' + 15 - i), stats));
        }

        JavalinTest.test(app(holderOf(players, Set.of()), 0), (server, client) -> {
            JsonNode boards = JSON.readTree(client.get("/records/overview").body().string()).get("leaderboards");
            for (String key : HEADLINE) {
                for (JsonNode entry : boards.get(key)) {
                    JsonNode profile = JSON.readTree(
                            client.get("/records/players/" + entry.get("playerId").asText()).body().string());

                    assertThat(entry.get("rank").asInt()).as(key + " " + entry.get("playerName").asText())
                            .isEqualTo(profile.get("ranks").get(key).asInt());
                    assertThat(entry.get("value").asDouble()).isEqualTo(profile.get("stats").get(key).asDouble());
                }
            }
        });
    }

    @Test
    void overviewJsonIsCachedPerSnapshotAndOnlineCount() throws Exception {
        ObjectMapper mapper = spy(new ObjectMapper());
        var holder = holderOf(List.of(player(1, "Alice", Map.of(StatKeys.DEATHS, 4.0))), Set.of());
        AtomicInteger online = new AtomicInteger(2);
        Javalin app = Javalin.create(cfg -> cfg.jsonMapper(new JavalinJackson(mapper, true)));
        StatsOverviewRoutes.register(app, holder, online::get);

        JavalinTest.test(app, (server, client) -> {
            String first = client.get("/records/overview").body().string();
            String second = client.get("/records/overview").body().string();
            assertThat(second).isEqualTo(first);
            assertThat(JSON.readTree(first).get("onlinePlayerCount").asInt()).isEqualTo(2);
            verify(mapper, times(1)).writeValueAsString(any());

            online.set(5);
            String updated = client.get("/records/overview").body().string();
            assertThat(client.get("/records/overview").body().string()).isEqualTo(updated);
            assertThat(JSON.readTree(updated).get("onlinePlayerCount").asInt()).isEqualTo(5);
            verify(mapper, times(2)).writeValueAsString(any());
        });
    }

    private static List<String> entries(JsonNode board) {
        List<String> out = new ArrayList<>();
        for (JsonNode e : board) {
            out.add(e.get("rank").asInt() + " " + e.get("playerName").asText() + " " + e.get("value").asDouble());
        }
        return out;
    }
}
