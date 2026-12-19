package de.kreiscraft.modules.api.stats;

import io.javalin.json.JsonMapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable, Bukkit-free view of everything the HTTP handlers serve, rebuilt from the database
 * after each change. Later endpoints (profiles, overview) derive their data from {@link #players()}
 * so every number comes from one consistent snapshot.
 */
public final class StatsSnapshot {

    public static final Comparator<StoredPlayer> BY_NAME = Comparator
            .comparing((StoredPlayer p) -> p.name().toLowerCase(Locale.ROOT))
            .thenComparing(StoredPlayer::name).thenComparing(StoredPlayer::uuid);

    private final List<StoredPlayer> players;
    private final List<PlayerSummary> summaries;
    private final StatRankings rankings;
    private final PlayerLookup lookup;
    private final StatsOverview baseOverview;
    private volatile String playersJson;
    private volatile String offlineJson;
    private volatile CachedOverview overviewJson;

    public StatsSnapshot(List<StoredPlayer> players, List<PlayerSummary> summaries, StatRankings rankings,
            PlayerLookup lookup) {
        this.players = List.copyOf(players);
        this.summaries = List.copyOf(summaries);
        this.rankings = rankings;
        this.lookup = lookup;
        this.baseOverview = StatsOverview.compute(this.players, rankings, 0);
    }

    /** Eligible players (not hidden, excluded or banned), sorted by name. */
    public List<StoredPlayer> players() {
        return players;
    }

    /** One {@code PlayerSummary} per eligible player, sorted by name. */
    public List<PlayerSummary> summaries() {
        return summaries;
    }

    /** Rank of every eligible player for every stat key. */
    public StatRankings rankings() {
        return rankings;
    }

    /** Finds an eligible player by uuid or username. */
    public PlayerLookup lookup() {
        return lookup;
    }

    /** Returns the precomputed overview with the current online count attached. */
    StatsOverview overview(int onlinePlayerCount) {
        return new StatsOverview(baseOverview.playerCount(), onlinePlayerCount, baseOverview.totals(),
                baseOverview.leaderboards());
    }

    String playersJson(JsonMapper mapper) {
        String cached = playersJson;
        if (cached == null) {
            cached = mapper.toJsonString(summaries, List.class);
            playersJson = cached;
        }
        return cached;
    }

    String offlineJson(JsonMapper mapper) {
        String cached = offlineJson;
        if (cached == null) {
            List<PlayerSummary> offline = new ArrayList<>();
            for (PlayerSummary summary : summaries) {
                if (!summary.online()) {
                    offline.add(summary);
                }
            }
            cached = mapper.toJsonString(offline, List.class);
            offlineJson = cached;
        }
        return cached;
    }

    String overviewJson(JsonMapper mapper, int onlinePlayerCount) {
        CachedOverview cached = overviewJson;
        if (cached != null && cached.onlineCount() == onlinePlayerCount) {
            return cached.json();
        }
        String json = mapper.toJsonString(overview(onlinePlayerCount), StatsOverview.class);
        overviewJson = new CachedOverview(onlinePlayerCount, json);
        return json;
    }

    /** Builds a snapshot from every stored player, dropping hidden players and {@code excluded} uuids. */
    public static StatsSnapshot build(List<StoredPlayer> stored, Set<UUID> excluded) {
        return build(stored, excluded, Set.of());
    }

    /**
     * Builds a snapshot from every stored player. Only eligible players are kept: not hidden, not in
     * {@code excluded} and not in {@code banned} (the server's ban list).
     */
    public static StatsSnapshot build(List<StoredPlayer> stored, Set<UUID> excluded, Set<UUID> banned) {
        List<StoredPlayer> filtered = new ArrayList<>(stored.size());
        for (StoredPlayer p : stored) {
            if (!p.hidden() && !excluded.contains(p.uuid()) && !banned.contains(p.uuid())) {
                filtered.add(p);
            }
        }
        List<StoredPlayer> eligible = StatRankings.sortByName(filtered);
        List<PlayerSummary> summaries = new ArrayList<>(eligible.size());
        for (StoredPlayer p : eligible) {
            summaries.add(PlayerSummary.of(p));
        }
        return new StatsSnapshot(eligible, summaries, StatRankings.ofSorted(eligible), PlayerLookup.of(eligible));
    }

    private record CachedOverview(int onlineCount, String json) {
    }
}
