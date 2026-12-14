package de.kreiscraft.modules.api.scene;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.kreiscraft.core.event.EventBus;
import de.kreiscraft.modules.api.stats.ActivityEvent;
import de.kreiscraft.modules.api.stats.ActivityEventPage;
import de.kreiscraft.modules.api.stats.EventData;
import de.kreiscraft.modules.api.stats.EventQuery;
import de.kreiscraft.modules.api.stats.NewActivityEvent;
import de.kreiscraft.modules.api.stats.StatsConfig;
import de.kreiscraft.modules.api.stats.StatsFeature;
import de.kreiscraft.testsupport.MockScheduler;
import de.kreiscraft.testsupport.OpenApiContract;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class ActivityMessageTest {

    private static final long AT = Instant.parse("2026-12-14T10:00:00Z").toEpochMilli();
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dir;

    private ServerMock server;
    private PlayerMock alice;
    private PlayerMock bob;
    private SceneEvents scene;
    private StatsFeature feature;
    private final List<SceneEvents.Message> messages = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        alice = server.addPlayer("Alice");
        bob = server.addPlayer("Bob");
        MockScheduler scheduler = new MockScheduler();
        scene = new SceneEvents(server, scheduler);
        scene.start(messages::add);
        org.bukkit.Server stub = mock(org.bukkit.Server.class);
        when(stub.getOnlinePlayers()).thenReturn(List.of());
        when(stub.getOfflinePlayers()).thenReturn(new org.bukkit.OfflinePlayer[0]);
        feature = StatsFeature.start(new StatsConfig(true, 0, 0, 0, null, null), dir, stub, scheduler,
                mock(EventBus.class), Logger.getLogger("test"),
                Clock.fixed(Instant.ofEpochMilli(AT), ZoneOffset.UTC));
        scene.followActivity(feature.service(), scheduler);
        feature.store().recordJoin(alice.getUniqueId(), "Alice", 1L);
        feature.store().recordJoin(bob.getUniqueId(), "Bob", 1L);
    }

    @AfterEach
    void tearDown() {
        feature.stop();
        scene.stop();
        MockBukkit.unmock();
    }

    @Test
    void aDeathPvpKillAndAdvancementEachProduceOneActivityMessageEqualToTheFeedEntry() throws Exception {
        store(new NewActivityEvent(ActivityEvent.DEATH, AT, alice.getUniqueId(), null, "fell from a high place",
                new EventData("fall", null, null, null)));
        store(new NewActivityEvent(ActivityEvent.PVP_KILL, AT, bob.getUniqueId(), alice.getUniqueId(),
                "slew Alice with Diamond Sword", new EventData(null, null, "Diamond Sword", null)));
        store(new NewActivityEvent(ActivityEvent.ADVANCEMENT, AT, alice.getUniqueId(), null,
                "has made the advancement Diamonds!",
                new EventData(null, null, null,
                        new ActivityEvent.Advancement("story/mine_diamond", "Diamonds!", "task"))));

        ActivityEventPage feed = feature.events().page(new EventQuery(30, null, null, null));
        List<SceneEvents.Message> activity = messages.stream().filter(m -> m.type().equals("activity")).toList();
        assertThat(activity).hasSize(3);
        assertThat(feed.events()).hasSize(3);
        for (int i = 0; i < 3; i++) {
            ActivityEvent expected = feed.events().get(2 - i);
            SceneEvents.Message message = activity.get(i);
            assertThat(message.version()).isEqualTo(1);
            assertThat(message.occurredAt()).isEqualTo("2026-12-14T10:00:00Z");
            assertThat(message.data()).isEqualTo(expected);
            JsonNode body = JSON.readTree(JSON.writeValueAsString(message));
            assertThat(body.at("/data")).isEqualTo(JSON.readTree(JSON.writeValueAsString(expected)));
            assertThat(OpenApiContract.violations("SceneMessage", JSON.writeValueAsString(message))).isEmpty();
        }
        assertThat(activity.get(0).data()).extracting("id").isEqualTo("1");
    }

    @Test
    void vanishedSubjectsAndVictimsProduceNoActivityMessage() throws Exception {
        alice.setInvisible(true);

        store(new NewActivityEvent(ActivityEvent.DEATH, AT, alice.getUniqueId(), null, "died",
                new EventData("fall", null, null, null)));
        store(new NewActivityEvent(ActivityEvent.PVP_KILL, AT, bob.getUniqueId(), alice.getUniqueId(),
                "slew Alice with their bare hands", new EventData(null, null, "their bare hands", null)));

        assertThat(messages).extracting(SceneEvents.Message::type).doesNotContain("activity");
        assertThat(feature.events().page(new EventQuery(30, null, null, null)).events()).hasSize(2);
    }

    @Test
    void hiddenAndBannedSubjectsAndVictimsProduceNoActivityMessageEvenForAnAlreadyStoredEvent() throws Exception {
        ActivityEvent aliceDied = new ActivityEvent("1", ActivityEvent.DEATH, alice.getUniqueId().toString(), "Alice",
                "2026-12-14T10:00:00Z", "died", null, null, null, null, null);
        ActivityEvent bobKilledAlice = new ActivityEvent("2", ActivityEvent.PVP_KILL, bob.getUniqueId().toString(),
                "Bob", "2026-12-14T10:00:00Z", "slew Alice", null, null,
                new ActivityEvent.PlayerRef(alice.getUniqueId().toString(), "Alice"), "their bare hands", null);

        scene.activity(aliceDied);
        assertThat(messages).hasSize(1);

        hide("Alice", true);
        feature.service().bannedPlayers(java.util.Set.of(bob.getUniqueId()));
        hide("Bob", false);
        scene.activity(aliceDied);
        scene.activity(bobKilledAlice);
        assertThat(messages).hasSize(1);

        hide("Alice", false);
        scene.activity(aliceDied);
        scene.activity(bobKilledAlice);
        assertThat(messages).hasSize(2);

        feature.service().bannedPlayers(java.util.Set.of());
        hide("Bob", false);
        scene.activity(bobKilledAlice);
        assertThat(messages).hasSize(3);
    }

    @Test
    void nothingIsSentWhileTheSceneStreamIsStopped() throws Exception {
        scene.stop();

        store(new NewActivityEvent(ActivityEvent.DEATH, AT, bob.getUniqueId(), null, "died",
                new EventData(null, null, null, null)));

        assertThat(messages).isEmpty();
    }

    /** Sets the flag and, because the writer runs in order, also waits for everything queued before. */
    private void hide(String name, boolean hidden) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        feature.service().setHidden(name, hidden, result -> done.countDown());
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private void store(NewActivityEvent event) throws Exception {
        CountDownLatch stored = new CountDownLatch(1);
        feature.service().addEventListener(e -> stored.countDown());
        feature.service().eventOccurred(event);
        assertThat(stored.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
