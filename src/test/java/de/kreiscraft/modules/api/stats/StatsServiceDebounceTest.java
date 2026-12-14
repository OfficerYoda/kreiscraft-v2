package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.testsupport.MockScheduler;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsServiceDebounceTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final Duration DELAY = Duration.ofSeconds(2);

    @TempDir
    Path dir;

    private StatsStore store;
    private StatsSnapshotHolder holder;
    private MockScheduler scheduler;
    private StatsService service;

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        holder = new StatsSnapshotHolder();
        scheduler = new MockScheduler();
        service = new StatsService(store, holder, Set.of(), Runnable::run,
                Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC), Logger.getLogger("test"),
                scheduler, DELAY);
        service.initialize(Set.of());
        service.sweepFinished();
        scheduler.advance(DELAY);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    @Test
    void aWriteIsNotPublishedBeforeTheDelayHasPassed() {
        StatsSnapshot before = holder.current();

        service.playerJoined(ALICE, "Alice", 1_000L);
        scheduler.advance(DELAY.minusMillis(1));

        assertThat(holder.current()).isSameAs(before);
        assertThat(holder.current().summaries()).isEmpty();
    }

    @Test
    void writesWithinTheWindowCoalesceIntoOnePublish() {
        service.playerJoined(ALICE, "Alice", 1_000L);
        scheduler.advance(Duration.ofMillis(500));
        service.playerJoined(BOB, "Bob", 1_000L);
        service.statsRefreshed(ALICE, StatsReading.of(Map.of(StatKeys.DEATHS, 3.0)));
        scheduler.advance(Duration.ofMillis(1_499));
        StatsSnapshot before = holder.current();
        assertThat(before.summaries()).isEmpty();

        scheduler.advance(Duration.ofMillis(1));
        StatsSnapshot published = holder.current();

        assertThat(published).isNotSameAs(before);
        assertThat(published.summaries()).extracting(PlayerSummary::name).containsExactlyInAnyOrder("Alice", "Bob");
        scheduler.advance(Duration.ofMinutes(1));
        assertThat(holder.current()).isSameAs(published);
    }

    @Test
    void aWriteAfterTheWindowSchedulesAnotherPublish() {
        service.playerJoined(ALICE, "Alice", 1_000L);
        scheduler.advance(DELAY);
        StatsSnapshot first = holder.current();

        service.playerJoined(BOB, "Bob", 1_000L);
        assertThat(holder.current()).isSameAs(first);
        scheduler.advance(DELAY);

        assertThat(holder.current()).isNotSameAs(first);
        assertThat(holder.current().summaries()).extracting(PlayerSummary::name)
                .containsExactlyInAnyOrder("Alice", "Bob");
    }

    @Test
    void everyKindOfWriteGoesThroughTheSameDelay() {
        service.playerJoined(ALICE, "Alice", 1_000L);
        scheduler.advance(DELAY);

        service.setHidden("Alice", true, result -> {
        });
        assertThat(holder.current().summaries()).hasSize(1);
        scheduler.advance(DELAY);
        assertThat(holder.current().summaries()).isEmpty();

        service.setHidden("Alice", false, result -> {
        });
        assertThat(holder.current().summaries()).isEmpty();
        scheduler.advance(DELAY);
        assertThat(holder.current().summaries()).hasSize(1);

        service.bannedPlayers(Set.of(ALICE));
        assertThat(holder.current().summaries()).hasSize(1);
        scheduler.advance(DELAY);
        assertThat(holder.current().summaries()).isEmpty();
    }

    @Test
    void theFirstSnapshotOfTheSweepAlsoWaitsForTheDelay() throws Exception {
        StatsSnapshotHolder fresh = new StatsSnapshotHolder();
        StatsService early = new StatsService(store, fresh, Set.of(), Runnable::run, Clock.systemUTC(),
                Logger.getLogger("test"), scheduler, DELAY);

        early.sweepFinished();
        assertThat(fresh.current()).isNull();
        scheduler.advance(DELAY);

        assertThat(fresh.current()).isNotNull();
    }

    @Test
    void aPendingPublishIsSkippedWhileSuspended() {
        service.playerJoined(ALICE, "Alice", 1_000L);

        service.suspendPublishing();
        scheduler.advance(DELAY.multipliedBy(2));

        assertThat(holder.current()).isNull();
    }

    @Test
    void aPendingPublishIsSkippedBeforeTheSweepFinished() {
        StatsSnapshotHolder fresh = new StatsSnapshotHolder();
        StatsService early = new StatsService(store, fresh, Set.of(), Runnable::run, Clock.systemUTC(),
                Logger.getLogger("test"), scheduler, DELAY);

        early.playerJoined(ALICE, "Alice", 1_000L);
        scheduler.advance(DELAY.multipliedBy(2));

        assertThat(fresh.current()).isNull();
    }

    @Test
    void publishingResumesAfterSuspensionOnceTheSweepFinishedAndTheDelayPassed() {
        service.suspendPublishing();
        service.playerJoined(ALICE, "Alice", 1_000L);
        scheduler.advance(DELAY);
        assertThat(holder.current()).isNull();

        service.sweepFinished();
        assertThat(holder.current()).isNull();
        scheduler.advance(DELAY);

        assertThat(holder.current().summaries()).extracting(PlayerSummary::name).containsExactly("Alice");
    }

    @Test
    void closingCancelsThePendingPublishAndLaterWritesScheduleNothing() {
        StatsSnapshot before = holder.current();
        service.playerJoined(ALICE, "Alice", 1_000L);

        service.close();
        service.playerJoined(BOB, "Bob", 1_000L);
        scheduler.advance(DELAY.multipliedBy(2));

        assertThat(holder.current()).isSameAs(before);
        assertThat(scheduler.pendingTasks()).isZero();
    }
}
