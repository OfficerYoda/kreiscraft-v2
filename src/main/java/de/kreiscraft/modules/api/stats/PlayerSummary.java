package de.kreiscraft.modules.api.stats;

import java.time.Instant;

/** The {@code PlayerSummary} schema of {@code GET /records/players}. */
public record PlayerSummary(String uuid, String name, boolean online, String lastSeenAt, long playtimeSeconds,
        int deaths) {

    static PlayerSummary of(StoredPlayer player) {
        return new PlayerSummary(player.uuid().toString(), player.name(), player.online(),
                player.online() ? null : Instant.ofEpochMilli(player.lastSeenAt()).toString(),
                (long) player.stat(StatKeys.PLAYTIME_SECONDS), (int) player.stat(StatKeys.DEATHS));
    }
}
