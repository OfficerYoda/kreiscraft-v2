package de.kreiscraft.modules.api.stats;

import de.kreiscraft.testsupport.MockScheduler;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsEligibilityTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final UUID CAROL = new UUID(0, 3);
    private static final long AT = 1_700_000_000_000L;

    @TempDir
    Path dir;

    private final MockScheduler scheduler = new MockScheduler();
    private StatsStore store;
    private StatsSnapshotHolder holder;
    private StatsService service;

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        holder = new StatsSnapshotHolder();
        service = new StatsService(store, holder, Set.of(CAROL), Runnable::run,
                Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC), Logger.getLogger("test"), scheduler,
                StatsService.DEFAULT_REBUILD_DELAY);
        service.initialize(Set.of());
        service.playersRefreshed(List.of(
                refresh(ALICE, "Alice", 100), refresh(BOB, "Bob", 300), refresh(CAROL, "Carol", 200)));
        service.sweepFinished();
        flush();
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private static PlayerRefresh refresh(UUID uuid, String name, double playtime) {
        return new PlayerRefresh(uuid, name, 1_000L, 2_000L,
                StatsReading.of(Map.of(StatKeys.PLAYTIME_SECONDS, playtime)));
    }

    private static NewActivityEvent death(UUID who) {
        return new NewActivityEvent(ActivityEvent.DEATH, AT, who, null, "drowned",
                new EventData("drown", null, null, null));
    }

    private void flush() {
        scheduler.advance(StatsService.DEFAULT_REBUILD_DELAY);
    }

    private List<String> names() {
        flush();
        return holder.current().summaries().stream().map(PlayerSummary::name).toList();
    }

    private VisibilityResult setHidden(String target, boolean hidden) {
        List<VisibilityResult> results = new ArrayList<>();
        service.setHidden(target, hidden, results::add);
        assertThat(results).hasSize(1);
        return results.getFirst();
    }

    private List<ActivityEvent> feed() throws Exception {
        return service.events().page(new EventQuery(30, null, null, null)).events();
    }

    @Test
    void bannedPlayersLeaveTheSnapshotOnTheNextRebuildAndComeBackWhenUnbanned() {
        assertThat(names()).containsExactly("Alice", "Bob");

        service.bannedPlayers(Set.of(BOB));
        assertThat(names()).containsExactly("Alice");
        assertThat(holder.current().rankings().rank(ALICE, StatKeys.PLAYTIME_SECONDS)).isEqualTo(1);
        assertThat(holder.current().lookup().find("Bob")).isEmpty();

        service.bannedPlayers(Set.of());
        assertThat(names()).containsExactly("Alice", "Bob");
    }

    @Test
    void aBanKnownBeforeTheFirstSweepEndsIsInTheFirstSnapshot() {
        StatsSnapshotHolder fresh = new StatsSnapshotHolder();
        StatsService early = new StatsService(store, fresh, Set.of(), Runnable::run, Clock.systemUTC(),
                Logger.getLogger("test"), scheduler, StatsService.DEFAULT_REBUILD_DELAY);
        early.bannedPlayers(Set.of(ALICE));

        early.sweepFinished();
        flush();

        assertThat(fresh.current().summaries()).extracting(PlayerSummary::name).containsExactly("Bob", "Carol");
    }

    @Test
    void hidingByNameOrUuidRebuildsTheSnapshotAndUnhidingRestores() throws Exception {
        assertThat(setHidden("bob", true))
                .isEqualTo(new VisibilityResult(VisibilityResult.Status.CHANGED, BOB, "Bob"));
        assertThat(names()).containsExactly("Alice");
        assertThat(holder.current().rankings().playerCount()).isEqualTo(1);
        assertThat(store.loadPlayers()).filteredOn(StoredPlayer::hidden).extracting(StoredPlayer::name)
                .containsExactly("Bob");

        assertThat(setHidden(BOB.toString(), false).status()).isEqualTo(VisibilityResult.Status.CHANGED);
        assertThat(names()).containsExactly("Alice", "Bob");
    }

    @Test
    void hidingTwiceOrUnhidingAVisiblePlayerChangesNothing() {
        assertThat(setHidden("Alice", false).status()).isEqualTo(VisibilityResult.Status.UNCHANGED);
        setHidden("Alice", true);
        assertThat(setHidden("Alice", true).status()).isEqualTo(VisibilityResult.Status.UNCHANGED);
    }

    @Test
    void anUnknownPlayerCannotBeHidden() {
        assertThat(setHidden("Nobody", true).status()).isEqualTo(VisibilityResult.Status.UNKNOWN_PLAYER);
        assertThat(setHidden(new UUID(0, 99).toString(), true).status())
                .isEqualTo(VisibilityResult.Status.UNKNOWN_PLAYER);
    }

    @Test
    void hiddenBannedAndExcludedPlayersProduceNoNewEventsAsSubjectOrVictim() throws Exception {
        List<ActivityEvent> live = new ArrayList<>();
        service.addEventListener(live::add);
        NewActivityEvent killedByAlice = new NewActivityEvent(ActivityEvent.PVP_KILL, AT, ALICE, BOB, "slew Bob",
                new EventData(null, null, "their bare hands", null));
        setHidden("Bob", true);

        service.eventOccurred(death(BOB));
        service.eventOccurred(killedByAlice);
        service.bannedPlayers(Set.of(ALICE));
        service.eventOccurred(death(ALICE));
        service.eventOccurred(death(CAROL));

        assertThat(feed()).isEmpty();
        assertThat(live).isEmpty();

        service.bannedPlayers(Set.of());
        setHidden("Bob", false);
        service.eventOccurred(death(BOB));
        assertThat(feed()).hasSize(1);
        assertThat(live).hasSize(1);
    }

    @Test
    void eventsStoredBeforeHidingOrBanningAreFilteredAtReadTime() throws Exception {
        service.eventOccurred(death(ALICE));
        service.eventOccurred(death(BOB));
        service.eventOccurred(new NewActivityEvent(ActivityEvent.PVP_KILL, AT, ALICE, BOB, "slew Bob",
                new EventData(null, null, "their bare hands", null)));
        assertThat(feed()).hasSize(3);

        setHidden("Alice", true);
        assertThat(feed()).extracting(ActivityEvent::playerId).containsExactly(BOB.toString());

        setHidden("Alice", false);
        service.bannedPlayers(Set.of(BOB));
        assertThat(feed()).extracting(ActivityEvent::playerId).containsExactly(ALICE.toString());

        service.bannedPlayers(Set.of());
        assertThat(feed()).hasSize(3);
    }

    @Test
    void isEligibleCoversHiddenBannedAndExcludedPlayers() {
        assertThat(service.isEligible(ALICE)).isTrue();
        assertThat(service.isEligible(CAROL)).isFalse();

        service.bannedPlayers(Set.of(ALICE));
        assertThat(service.isEligible(ALICE)).isFalse();
        service.bannedPlayers(Set.of());
        assertThat(service.isEligible(ALICE)).isTrue();

        setHidden("Alice", true);
        assertThat(service.isEligible(ALICE)).isFalse();
        setHidden("Alice", false);
        assertThat(service.isEligible(ALICE)).isTrue();
    }

    @Test
    void aPlayerHiddenInAnEarlierRunStaysHiddenAfterRestart() {
        setHidden("Alice", true);

        StatsService restarted = new StatsService(store, new StatsSnapshotHolder(), Set.of(), Runnable::run,
                Clock.systemUTC(), Logger.getLogger("test"), scheduler, StatsService.DEFAULT_REBUILD_DELAY);
        restarted.initialize(Set.of());

        assertThat(restarted.isEligible(ALICE)).isFalse();
    }
}
