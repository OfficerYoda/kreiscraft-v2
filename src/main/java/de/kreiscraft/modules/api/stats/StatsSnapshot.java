package de.kreiscraft.modules.api.stats;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable, Bukkit-free view of everything the HTTP handlers serve, rebuilt from the database
 * after each change. Later endpoints (profiles, overview) derive their data from {@link #players()}
 * so every number comes from one consistent snapshot.
 *
 * @param players eligible players (not hidden, excluded or banned), sorted by name
 * @param summaries one {@code PlayerSummary} per eligible player, sorted by name
 * @param rankings rank of every eligible player for every stat key
 * @param lookup finds an eligible player by uuid or username
 */
public record StatsSnapshot(List<StoredPlayer> players, List<PlayerSummary> summaries, StatRankings rankings,
        PlayerLookup lookup) {

    public static final Comparator<StoredPlayer> BY_NAME = Comparator
            .comparing((StoredPlayer p) -> p.name().toLowerCase(Locale.ROOT))
            .thenComparing(StoredPlayer::name).thenComparing(StoredPlayer::uuid);

    public StatsSnapshot {
        players = List.copyOf(players);
        summaries = List.copyOf(summaries);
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
        List<StoredPlayer> eligible = stored.stream()
                .filter(p -> !p.hidden() && !excluded.contains(p.uuid()) && !banned.contains(p.uuid()))
                .sorted(BY_NAME)
                .toList();
        return new StatsSnapshot(eligible, eligible.stream().map(PlayerSummary::of).toList(),
                StatRankings.of(eligible), PlayerLookup.of(eligible));
    }
}
