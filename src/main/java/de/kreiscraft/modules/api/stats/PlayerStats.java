package de.kreiscraft.modules.api.stats;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code PlayerStats} schema of {@code GET /records/players/{player}}: the summary fields plus
 * every stat, its rank, distance by mode and favourites. The contract spells the favourites
 * {@code favorites}.
 */
public record PlayerStats(String uuid, String name, boolean online, String lastSeenAt, long playtimeSeconds,
        int deaths, String firstJoinedAt, Map<String, Number> stats, Map<String, Integer> ranks, int playerCount,
        Map<String, Number> distanceByMode, Map<String, List<Tally>> favorites) {

    /** Distance modes in contract order. */
    static final List<String> DISTANCE_MODES = List.of("walk", "sprint", "crouch", "swim", "walkOnWater",
            "walkUnderWater", "climb", "fall", "fly", "elytra", "boat", "minecart", "horse", "pig", "strider",
            "happyGhast", "nautilus");

    private static final List<String> FAVOURITE_LISTS = List.of(Tallies.MINED, Tallies.PLACED, Tallies.KILLED,
            Tallies.BRED);

    /** Builds the document of a ranked player; missing stored values read as zero. */
    public static PlayerStats of(StoredPlayer player, StatRankings rankings) {
        PlayerSummary summary = PlayerSummary.of(player);
        Map<String, Number> stats = new LinkedHashMap<>();
        Map<String, Integer> ranks = new LinkedHashMap<>();
        for (String key : StatKeys.ALL) {
            stats.put(key, number(player.stat(key)));
            ranks.put(key, rankings.rank(player.uuid(), key));
        }
        Map<String, Number> distances = new LinkedHashMap<>();
        for (String mode : DISTANCE_MODES) {
            distances.put(mode, number(player.distanceByMode().getOrDefault(mode, 0.0)));
        }
        Map<String, List<Tally>> favorites = new LinkedHashMap<>();
        for (String list : FAVOURITE_LISTS) {
            favorites.put(list, top(player.tallies().getOrDefault(list, List.of())));
        }
        return new PlayerStats(summary.uuid(), summary.name(), summary.online(), summary.lastSeenAt(),
                summary.playtimeSeconds(), summary.deaths(), Instant.ofEpochMilli(player.firstJoinedAt()).toString(),
                stats, ranks, rankings.playerCount(), distances, favorites);
    }

    private static Number number(double value) {
        return value == Math.rint(value) && Math.abs(value) < 1e15 ? (Number) (long) value : (Number) value;
    }

    private static List<Tally> top(List<Tally> tallies) {
        return tallies.stream()
                .sorted(Comparator.comparingLong(Tally::count).reversed().thenComparing(Tally::id))
                .limit(StatsMapper.FAVOURITES).toList();
    }
}
