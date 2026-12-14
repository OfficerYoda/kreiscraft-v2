package de.kreiscraft.modules.api.stats;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Finds an eligible player from the {@code {player}} path segment: a UUID or an exact username,
 * case-insensitive. A UUID can never be a valid username, so the two cannot clash.
 */
public final class PlayerLookup {

    private static final Pattern USERNAME = Pattern.compile("[a-zA-Z0-9_]{1,16}");
    private static final Pattern UUID_TEXT = Pattern
            .compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** When names clash, the online player wins, then whoever was seen last. */
    private static final Comparator<StoredPlayer> PREFERRED = Comparator
            .comparing(StoredPlayer::online).thenComparingLong(p -> p.online() ? 0 : p.lastSeenAt());

    private final Map<UUID, StoredPlayer> byUuid;
    private final Map<String, StoredPlayer> byName;

    private PlayerLookup(Map<UUID, StoredPlayer> byUuid, Map<String, StoredPlayer> byName) {
        this.byUuid = byUuid;
        this.byName = byName;
    }

    public static PlayerLookup of(List<StoredPlayer> eligible) {
        Map<UUID, StoredPlayer> byUuid = new HashMap<>();
        Map<String, StoredPlayer> byName = new HashMap<>();
        for (StoredPlayer player : eligible) {
            byUuid.put(player.uuid(), player);
            byName.merge(player.name().toLowerCase(Locale.ROOT), player,
                    (a, b) -> PREFERRED.compare(a, b) >= 0 ? a : b);
        }
        return new PlayerLookup(Map.copyOf(byUuid), Map.copyOf(byName));
    }

    /** Whether {@code segment} is shaped like a username or a dashed UUID. */
    public static boolean isValidSegment(String segment) {
        return USERNAME.matcher(segment).matches() || UUID_TEXT.matcher(segment).matches();
    }

    /** The player for a valid segment, or empty when never seen, hidden or excluded. */
    public Optional<StoredPlayer> find(String segment) {
        if (UUID_TEXT.matcher(segment).matches()) {
            return Optional.ofNullable(byUuid.get(UUID.fromString(segment)));
        }
        return Optional.ofNullable(byName.get(segment.toLowerCase(Locale.ROOT)));
    }
}
