package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EventLogTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final UUID CAROL = new UUID(0, 3);
    private static final long T0 = 1_700_000_000_000L;

    @TempDir
    Path dir;

    private StatsStore store;

    @BeforeEach
    void setUp() throws Exception {
        store = StatsStore.open(dir.resolve("stats.db"), MigrationSet.bundled());
        store.recordJoin(ALICE, "Alice", 1L);
        store.recordJoin(BOB, "Bob", 1L);
        store.recordJoin(CAROL, "Carol", 1L);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    private EventLog log(Set<UUID> excluded) {
        return new EventLog(store, excluded);
    }

    private static NewActivityEvent death(UUID who, long at, String text) {
        return new NewActivityEvent(ActivityEvent.DEATH, at, who, null, text,
                new EventData("fall", null, null, null));
    }

    private static EventQuery everything() {
        return new EventQuery(30, null, null, null);
    }

    @Test
    void appendReturnsTheStoredEventWithItsIdAndNames() throws Exception {
        EventLog log = log(Set.of());

        ActivityEvent stored = log.append(death(ALICE, T0, "fell from a high place"));

        assertThat(stored.id()).isEqualTo("1");
        assertThat(stored.type()).isEqualTo("death");
        assertThat(stored.playerId()).isEqualTo(ALICE.toString());
        assertThat(stored.playerName()).isEqualTo("Alice");
        assertThat(stored.at()).isEqualTo("2023-11-14T22:13:20Z");
        assertThat(stored.text()).isEqualTo("fell from a high place");
        assertThat(stored.cause()).isEqualTo("fall");
        assertThat(stored.victim()).isNull();
        assertThat(log.append(death(BOB, T0, "drowned")).id()).isEqualTo("2");
    }

    @Test
    void pageReturnsEventsNewestFirstAndRoundTripsEveryField() throws Exception {
        EventLog log = log(Set.of());
        log.append(death(ALICE, T0, "fell from a high place"));
        log.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 1, BOB, ALICE, "slew Alice with Diamond Sword",
                new EventData(null, null, "Diamond Sword", null)));
        log.append(new NewActivityEvent(ActivityEvent.ADVANCEMENT, T0 + 2, CAROL, null,
                "has made the advancement Diamonds!",
                new EventData(null, null, null, new ActivityEvent.Advancement("story/mine_diamond", "Diamonds!",
                        "task"))));

        ActivityEventPage page = log.page(everything());

        assertThat(page.events()).extracting(ActivityEvent::type).containsExactly("advancement", "pvp_kill", "death");
        ActivityEvent pvp = page.events().get(1);
        assertThat(pvp.playerName()).isEqualTo("Bob");
        assertThat(pvp.victim()).isEqualTo(new ActivityEvent.PlayerRef(ALICE.toString(), "Alice"));
        assertThat(pvp.weapon()).isEqualTo("Diamond Sword");
        assertThat(page.events().getFirst().advancement())
                .isEqualTo(new ActivityEvent.Advancement("story/mine_diamond", "Diamonds!", "task"));
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void sameTimestampIsOrderedBySequenceDescending() throws Exception {
        EventLog log = log(Set.of());
        log.append(death(ALICE, T0, "a"));
        log.append(death(BOB, T0, "b"));
        log.append(death(CAROL, T0, "c"));

        assertThat(log.page(everything()).events()).extracting(ActivityEvent::text).containsExactly("c", "b", "a");
    }

    @Test
    void pagesWithoutGapsOrRepeatsWhileEventsAreBeingWritten() throws Exception {
        EventLog log = log(Set.of());
        for (int i = 0; i < 7; i++) {
            log.append(death(ALICE, T0 + i / 2, "e" + i));
        }

        List<String> seen = new ArrayList<>();
        ActivityEventPage page = log.page(new EventQuery(3, null, null, null));
        page.events().forEach(e -> seen.add(e.text()));
        int writes = 0;
        while (page.nextCursor() != null) {
            log.append(death(BOB, T0 + 100 + writes, "new" + writes++));
            page = log.page(new EventQuery(3, page.nextCursor(), null, null));
            page.events().forEach(e -> seen.add(e.text()));
        }

        assertThat(seen).containsExactly("e6", "e5", "e4", "e3", "e2", "e1", "e0");
        assertThat(writes).isEqualTo(2);
    }

    @Test
    void nextCursorIsNullExactlyWhenNothingOlderMatches() throws Exception {
        EventLog log = log(Set.of());
        log.append(death(ALICE, T0, "a"));
        log.append(death(ALICE, T0 + 1, "b"));

        ActivityEventPage exact = log.page(new EventQuery(2, null, null, null));
        ActivityEventPage first = log.page(new EventQuery(1, null, null, null));

        assertThat(exact.events()).hasSize(2);
        assertThat(exact.nextCursor()).isNull();
        assertThat(first.nextCursor()).isNotNull();
        assertThat(log.page(new EventQuery(1, first.nextCursor(), null, null)).nextCursor()).isNull();
    }

    @Test
    void playerFilterMatchesSubjectOrVictim() throws Exception {
        EventLog log = log(Set.of());
        log.append(death(ALICE, T0, "alice died"));
        log.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 1, BOB, ALICE, "slew Alice with their bare hands",
                new EventData(null, null, "their bare hands", null)));
        log.append(death(CAROL, T0 + 2, "carol died"));
        log.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 3, CAROL, BOB, "slew Bob with Stick",
                new EventData(null, null, "Stick", null)));

        assertThat(log.page(new EventQuery(30, null, ALICE, null)).events()).extracting(ActivityEvent::type)
                .containsExactly("pvp_kill", "death");
        assertThat(log.page(new EventQuery(30, null, BOB, null)).events()).extracting(ActivityEvent::playerName)
                .containsExactly("Carol", "Bob");
    }

    @Test
    void typeFilterKeepsOnlyThatType() throws Exception {
        EventLog log = log(Set.of());
        log.append(death(ALICE, T0, "a"));
        log.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 1, BOB, ALICE, "x", new EventData(null, null,
                "their bare hands", null)));

        assertThat(log.page(new EventQuery(30, null, null, ActivityEvent.PVP_KILL)).events())
                .extracting(ActivityEvent::type).containsExactly("pvp_kill");
    }

    @Test
    void excludedAndHiddenPlayersNeverAppearEvenInOldRows() throws Exception {
        EventLog open = log(Set.of());
        open.append(death(ALICE, T0, "alice died"));
        open.append(death(BOB, T0 + 1, "bob died"));
        open.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 2, CAROL, BOB, "slew Bob",
                new EventData(null, null, "their bare hands", null)));
        open.append(death(CAROL, T0 + 3, "carol died"));

        assertThat(log(Set.of(BOB)).page(everything()).events()).extracting(ActivityEvent::text)
                .containsExactly("carol died", "alice died");

        hide(ALICE);
        assertThat(open.page(everything()).events()).extracting(ActivityEvent::text)
                .containsExactly("carol died", "slew Bob", "bob died");
    }

    @Test
    void ineligiblePlayersAreFilteredAsSubjectAndVictimAtReadTimeAndFollowTheSupplier() throws Exception {
        java.util.concurrent.atomic.AtomicReference<Set<UUID>> ineligible =
                new java.util.concurrent.atomic.AtomicReference<>(
                        Set.of());
        EventLog live = new EventLog(store, ineligible::get);
        live.append(death(ALICE, T0, "alice died"));
        live.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 1, CAROL, BOB, "slew Bob",
                new EventData(null, null, "their bare hands", null)));
        live.append(new NewActivityEvent(ActivityEvent.PVP_KILL, T0 + 2, BOB, CAROL, "slew Carol",
                new EventData(null, null, "their bare hands", null)));
        live.append(death(CAROL, T0 + 3, "carol died"));

        assertThat(live.page(everything()).events()).hasSize(4);

        ineligible.set(Set.of(BOB));
        assertThat(live.page(everything()).events()).extracting(ActivityEvent::text)
                .containsExactly("carol died", "alice died");
        assertThat(live.page(new EventQuery(30, null, BOB, null)).events()).isEmpty();

        ineligible.set(Set.of());
        assertThat(live.page(everything()).events()).hasSize(4);
    }

    @Test
    void cursorsRoundTripAndRejectGarbage() {
        String cursor = EventCursor.encode(T0, 42);

        assertThat(EventCursor.decode(cursor)).contains(new EventCursor(T0, 42));
        assertThat(cursor).doesNotContain("=", "+", "/");
        for (String bad : List.of("", "!!!", "bm9wZQ", "LTE6Mg", "YToxMg")) {
            assertThat(EventCursor.decode(bad)).as(bad).isEmpty();
        }
    }

    @Test
    void queryRejectsOutOfRangeLimits() {
        assertThatThrownBy(() -> new EventQuery(0, null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EventQuery(101, null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    private void hide(UUID uuid) throws Exception {
        try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("stats.db"));
                var s = c.createStatement()) {
            s.execute("UPDATE player SET hidden = 1 WHERE uuid = '" + uuid + "'");
        }
    }
}
