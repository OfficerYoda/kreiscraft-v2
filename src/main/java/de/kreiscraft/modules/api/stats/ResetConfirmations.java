package de.kreiscraft.modules.api.stats;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Remembers who asked for a destructive action so only they can confirm it, and only within the
 * window. A confirmation is consumed by {@link #confirm}.
 */
final class ResetConfirmations {

    private final Clock clock;
    private final Duration window;
    private final Map<String, Instant> pending = new HashMap<>();

    ResetConfirmations(Clock clock, Duration window) {
        this.clock = clock;
        this.window = window;
    }

    /** Starts (or restarts) the window for {@code sender}, a stable key such as a UUID or name. */
    synchronized void ask(String sender) {
        Instant now = clock.instant();
        pending.values().removeIf(deadline -> !deadline.isAfter(now));
        pending.put(sender, now.plus(window));
    }

    /** True once, if {@code sender} asked less than the window ago. */
    synchronized boolean confirm(String sender) {
        Instant deadline = pending.remove(sender);
        return deadline != null && clock.instant().isBefore(deadline);
    }
}
