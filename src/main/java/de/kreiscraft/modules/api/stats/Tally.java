package de.kreiscraft.modules.api.stats;

/** One favourite entry: a Minecraft id, its display name and a count. */
public record Tally(String id, String name, long count) {
}
