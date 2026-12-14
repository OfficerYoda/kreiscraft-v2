package de.kreiscraft.modules.api.stats;

import java.util.UUID;

/** A row of the {@code player} table without its statistics. */
record KnownPlayer(UUID uuid, String name, boolean hidden) {
}
