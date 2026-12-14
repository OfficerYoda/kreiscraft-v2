package de.kreiscraft.modules.api.stats;

import de.kreiscraft.testsupport.MockScheduler;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsServiceEventsTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);

    @TempDir
    Path dir;

    private final MockScheduler scheduler = new MockScheduler();
    private StatsStore store;
    private final Queue<Runnable> writerQueue = new ArrayDeque<>();

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        store.recordJoin(ALICE, "Alice", 1L);
        store.recordJoin(BOB, "Bob", 1L);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private StatsService service(Set<UUID> excluded) {
        return new StatsService(store, new StatsSnapshotHolder(), excluded, writerQueue::add,
                Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC), Logger.getLogger("test"), scheduler,
                StatsService.DEFAULT_REBUILD_DELAY);
    }

    private void runWriter() {
        while (!writerQueue.isEmpty()) {
            writerQueue.remove().run();
        }
    }

    private static NewActivityEvent death(UUID who) {
        return new NewActivityEvent(ActivityEvent.DEATH, 1_700_000_000_000L, who, null, "drowned",
                new EventData("drown", null, null, null));
    }

    @Test
    void insertsHappenOnTheWriterNotTheCallingThread() throws Exception {
        StatsService service = service(Set.of());

        service.eventOccurred(death(ALICE));

        assertThat(service.events().page(new EventQuery(30, null, null, null)).events()).isEmpty();
        runWriter();
        assertThat(service.events().page(new EventQuery(30, null, null, null)).events()).hasSize(1);
    }

    @Test
    void listenersReceiveTheStoredEventIncludingItsIdAfterTheInsert() throws Exception {
        StatsService service = service(Set.of());
        List<ActivityEvent> received = new ArrayList<>();
        service.addEventListener(received::add);

        service.eventOccurred(death(ALICE));
        service.eventOccurred(death(BOB));
        runWriter();

        assertThat(received).extracting(ActivityEvent::id).containsExactly("1", "2");
        assertThat(received).extracting(ActivityEvent::playerName).containsExactly("Alice", "Bob");
        assertThat(service.events().page(new EventQuery(30, null, null, null)).events())
                .containsExactly(received.get(1), received.get(0));
    }

    @Test
    void aFailingListenerDoesNotStopOthersOrLaterEvents() throws Exception {
        StatsService service = service(Set.of());
        List<ActivityEvent> received = new ArrayList<>();
        service.addEventListener(event -> {
            throw new IllegalStateException("boom");
        });
        service.addEventListener(received::add);

        service.eventOccurred(death(ALICE));
        service.eventOccurred(death(BOB));
        runWriter();

        assertThat(received).hasSize(2);
    }

    @Test
    void eventsOfExcludedPlayersAreNeitherStoredNorPublished() throws Exception {
        StatsService service = service(Set.of(BOB));
        List<ActivityEvent> received = new ArrayList<>();
        service.addEventListener(received::add);

        service.eventOccurred(death(BOB));
        service.eventOccurred(new NewActivityEvent(ActivityEvent.PVP_KILL, 1L, ALICE, BOB, "slew Bob",
                new EventData(null, null, "their bare hands", null)));
        runWriter();

        assertThat(received).isEmpty();
        int count = store.<Integer>read(c -> {
            try (var s = c.createStatement(); var rs = s.executeQuery("SELECT COUNT(*) FROM event")) {
                return rs.getInt(1);
            }
        });
        assertThat(count).isZero();
    }

    @Test
    void aFailingStoreIsLoggedNotThrown() {
        StatsService service = service(Set.of());
        store.close();

        service.eventOccurred(death(ALICE));
        runWriter();
    }
}
