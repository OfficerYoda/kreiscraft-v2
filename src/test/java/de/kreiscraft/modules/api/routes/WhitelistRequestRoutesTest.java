package de.kreiscraft.modules.api.routes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.modules.api.verification.WhitelistRequests;
import de.kreiscraft.shared.whitelist.WhitelistService;
import de.kreiscraft.testsupport.MockScheduler;
import io.javalin.Javalin;
import io.javalin.testtools.JavalinTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import okhttp3.RequestBody;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WhitelistRequestRoutesTest {
    @TempDir
    Path directory;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-10T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void publicRequestsArePersistentCaseInsensitiveAndNeverMutateTheWhitelist() {
        var whitelist = mock(WhitelistService.class);
        when(whitelist.allNames()).thenReturn(List.of());
        var requests = new WhitelistRequests(directory, mapper, clock);
        var app = Javalin.create();
        WhitelistRequestRoutes.register(app, requests, whitelist, new MockScheduler());
        JavalinTest.test(app, (server, client) -> {
            assertThat(client.get("/whitelist/Notch").body().string()).contains("not_requested");
            var created = client.post("/whitelist/Notch", RequestBody.create(new byte[0], null));
            assertThat(created.code()).isEqualTo(202);
            var body = mapper.readTree(created.body().string());
            assertThat(body.get("status").asText()).isEqualTo("pending");
            assertThat(body.get("requestedAt").asText()).isEqualTo(clock.instant().toString());
            assertThat(body.has("resolvedAt")).isFalse();
            var repeated = client.post("/whitelist/NOTCH", RequestBody.create(new byte[0], null));
            assertThat(repeated.code()).isEqualTo(200);
            assertThat(mapper.readTree(repeated.body().string())).isEqualTo(body);
            var restarted = new WhitelistRequests(directory, mapper, clock);
            assertThat(restarted.get("notch", false, false).body()).containsEntry("playerName", "Notch")
                    .containsEntry("submissionId", body.get("submissionId").asText());
            when(whitelist.allNames()).thenReturn(List.of("NOTCH"));
            assertThat(client.get("/whitelist/notch").body().string()).contains("whitelisted");
            when(whitelist.allNames()).thenReturn(List.of());
            assertThat(client.get("/whitelist/notch").body().string()).contains("pending");
            assertThat(client.post("/whitelist/notch?reopen=true", RequestBody.create(new byte[0], null)).code())
                    .isEqualTo(200);
            assertThat(client.get("/whitelist/bad-name").code()).isEqualTo(400);
            assertThat(client.post("/whitelist/bad-name", RequestBody.create(new byte[0], null)).code()).isEqualTo(400);
        });
        verify(whitelist, never()).addJavaPlayer("Notch");
    }

    @Test
    void deliveryIsIdempotentKeepsTheWebsiteIdAndNotifiesOnce() {
        var whitelist = mock(WhitelistService.class);
        when(whitelist.allNames()).thenReturn(List.of());
        var submitted = new java.util.ArrayList<WhitelistRequests.Entry>();
        var requests = new WhitelistRequests(directory, mapper, clock, submitted::add);
        var app = Javalin.create();
        WhitelistRequestRoutes.register(app, requests, whitelist, new MockScheduler());
        var id = "11111111-1111-4111-8111-111111111111";
        var delivery = java.util.Map.of("playerName", "Notch", "requestedAt", "2026-12-16T22:00:00.000Z",
                "submissionId", id);
        JavalinTest.test(app, (server, client) -> {
            var created = client.post("/whitelist", delivery);
            assertThat(created.code()).isEqualTo(202);
            var ack = mapper.readTree(created.body().string());
            assertThat(ack.get("submissionId").asText()).isEqualTo(id);
            assertThat(ack.get("accepted").isBoolean()).isTrue();
            assertThat(ack.get("accepted").asBoolean()).isTrue();
            assertThat(client.post("/whitelist", delivery).code()).isEqualTo(200);
            assertThat(client.post("/whitelist",
                    java.util.Map.of("playerName", "notch", "requestedAt", "2026-12-16T23:00:00Z",
                            "submissionId", "22222222-2222-4222-8222-222222222222")).code()).isEqualTo(200);
            assertThat(submitted).hasSize(1);
            assertThat(submitted.getFirst().submissionId()).isEqualTo(id);
            assertThat(submitted.getFirst().requestedAt()).isEqualTo("2026-12-16T22:00:00.000Z");
            var status = mapper.readTree(client.get("/whitelist/Notch").body().string());
            assertThat(status.get("status").asText()).isEqualTo("pending");
            assertThat(status.get("submissionId").asText()).isEqualTo(id);
        });
        verify(whitelist, never()).addJavaPlayer("Notch");
    }

    @Test
    void deliveryOfWhitelistedNamesIsAcknowledgedWithoutCreatingARequest() {
        var whitelist = mock(WhitelistService.class);
        when(whitelist.allNames()).thenReturn(List.of("Notch"));
        var app = Javalin.create();
        WhitelistRequestRoutes.register(app, new WhitelistRequests(directory, mapper, clock), whitelist,
                new MockScheduler());
        JavalinTest.test(app, (server, client) -> {
            var response = client.post("/whitelist", java.util.Map.of("playerName", "notch", "requestedAt",
                    "2026-12-16T22:00:00Z", "submissionId", "11111111-1111-4111-8111-111111111111"));
            assertThat(response.code()).isEqualTo(200);
            assertThat(mapper.readTree(response.body().string()).get("accepted").asBoolean()).isTrue();
        });
        assertThat(Files.exists(directory.resolve("notch.json"))).isFalse();
    }

    @Test
    void deliveryReopensDeclinedNamesOnlyForANewSubmissionId() throws Exception {
        var requests = new WhitelistRequests(directory, mapper, clock);
        var first = "11111111-1111-4111-8111-111111111111";
        var second = "22222222-2222-4222-8222-222222222222";
        assertThat(requests.deliver("Alice", "2026-12-16T22:00:00Z", first, false).statusCode()).isEqualTo(202);
        requests.resolve(requests.list().getFirst(), WhitelistRequests.Status.DECLINED);
        assertThat(requests.deliver("Alice", "2026-12-16T22:00:00Z", first, false).statusCode()).isEqualTo(200);
        assertThat(requests.get("Alice", false, false).body()).containsEntry("status", "declined");
        assertThat(requests.deliver("Alice", "2026-12-16T23:00:00Z", second, false).statusCode()).isEqualTo(202);
        assertThat(requests.get("Alice", false, false).body()).containsEntry("status", "pending")
                .containsEntry("submissionId", second);
    }

    @Test
    void deliveryRejectsMalformedBodiesAndSharesTheSubmissionQuota() throws Exception {
        var whitelist = mock(WhitelistService.class);
        when(whitelist.allNames()).thenReturn(List.of());
        var requests = new WhitelistRequests(directory, mapper, clock);
        var app = Javalin.create();
        WhitelistRequestRoutes.register(app, requests, whitelist, new MockScheduler());
        var id = "11111111-1111-4111-8111-111111111111";
        JavalinTest.test(app, (server, client) -> {
            assertThat(client.post("/whitelist", RequestBody.create(new byte[0], null)).code()).isEqualTo(400);
            assertThat(client.post("/whitelist", java.util.Map.of("playerName", "Notch")).code()).isEqualTo(400);
            assertThat(client.post("/whitelist", java.util.Map.of("playerName", "bad-name", "requestedAt",
                    "2026-12-16T22:00:00Z", "submissionId", id)).body().string()).contains("invalid_name");
            assertThat(client.post("/whitelist", java.util.Map.of("playerName", "Notch", "requestedAt", "yesterday",
                    "submissionId", id)).body().string()).contains("invalid_body");
            assertThat(client.post("/whitelist", java.util.Map.of("playerName", "Notch", "requestedAt",
                    "2026-12-16T22:00:00Z", "submissionId", "x; /op Notch")).body().string())
                    .contains("invalid_body");
        });
        assertThat(requests.list()).isEmpty();
        for (int i = 0; i < 60; i++) {
            assertThat(requests.deliver("Player" + i, "2026-12-16T22:00:00Z", java.util.UUID.randomUUID().toString(),
                    false).statusCode()).isEqualTo(202);
        }
        assertThat(requests.deliver("Player60", "2026-12-16T22:00:00Z", id, false).statusCode()).isEqualTo(429);
    }

    @Test
    void failedOrCorruptStorageReturns503WithoutOverwritingSubmissions() throws Exception {
        Files.writeString(directory.resolve("notch.json"), "broken");
        var whitelist = mock(WhitelistService.class);
        var app = Javalin.create();
        WhitelistRequestRoutes.register(app, new WhitelistRequests(directory, mapper, clock), whitelist,
                new MockScheduler());
        JavalinTest.test(app, (server, client) -> {
            assertThat(client.get("/whitelist/Notch").code()).isEqualTo(503);
            assertThat(client.post("/whitelist/Notch", RequestBody.create(new byte[0], null)).body().string())
                    .contains("storage_unavailable");
        });
        assertThat(Files.readString(directory.resolve("notch.json"))).isEqualTo("broken");
    }

    @Test
    void quotaLimitsOnlyNewNamesAndWhitelistedNamesDoNotCreateRequests() throws Exception {
        var requests = new WhitelistRequests(directory, mapper, clock);
        assertThat(requests.get("Alice", true, true).body()).containsEntry("status", "whitelisted");
        assertThat(Files.exists(directory.resolve("alice.json"))).isFalse();
        for (int i = 0; i < 60; i++) {
            assertThat(requests.get("Player" + i, true, false).statusCode()).isEqualTo(202);
        }
        assertThat(requests.get("Player60", true, false).statusCode()).isEqualTo(429);
        assertThat(requests.get("Player0", true, false).statusCode()).isEqualTo(200);
        assertThat(requests.get("Unknown", false, false).statusCode()).isEqualTo(200);
    }

    @Test
    void publicPollingReportsDecisionsAndOnlyExplicitPostReopensDeniedRequests() {
        var whitelist = mock(WhitelistService.class);
        when(whitelist.allNames()).thenReturn(List.of());
        var submitted = new java.util.ArrayList<WhitelistRequests.Entry>();
        var requests = new WhitelistRequests(directory, mapper, clock, submitted::add);
        var app = Javalin.create();
        WhitelistRequestRoutes.register(app, requests, whitelist, new MockScheduler());
        JavalinTest.test(app, (server, client) -> {
            client.post("/whitelist/Alice", RequestBody.create(new byte[0], null));
            requests.resolve(requests.list().getFirst(), WhitelistRequests.Status.DECLINED);
            var declined = mapper.readTree(client.get("/whitelist/Alice?reopen=true").body().string());
            assertThat(declined.get("status").asText()).isEqualTo("declined");
            assertThat(declined.get("resolvedAt").asText()).isEqualTo(clock.instant().toString());
            assertThat(client.post("/whitelist/Alice", RequestBody.create(new byte[0], null)).code()).isEqualTo(200);
            var reopened = client.post("/whitelist/Alice?reopen=true", RequestBody.create(new byte[0], null));
            assertThat(reopened.code()).isEqualTo(202);
            assertThat(mapper.readTree(reopened.body().string()).has("resolvedAt")).isFalse();
            assertThat(submitted).hasSize(2);
            assertThat(submitted.get(0).submissionId()).isNotEqualTo(submitted.get(1).submissionId());
            requests.resolve(requests.list().getFirst(), WhitelistRequests.Status.APPROVED);
            when(whitelist.allNames()).thenReturn(List.of("Alice"));
            var approved = mapper.readTree(client.get("/whitelist/Alice").body().string());
            assertThat(approved.get("status").asText()).isEqualTo("whitelisted");
            assertThat(approved.has("resolvedAt")).isTrue();
        });
    }
}
