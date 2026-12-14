package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ResetConfirmationsTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-14T10:00:00Z"));
    private final ResetConfirmations confirmations = new ResetConfirmations(clock, Duration.ofSeconds(30));

    @Test
    void theSenderWhoAskedCanConfirmWithinTheWindow() {
        confirmations.ask("alice");
        clock.advance(Duration.ofSeconds(29));

        assertThat(confirmations.confirm("alice")).isTrue();
    }

    @Test
    void confirmingAfterTheWindowFails() {
        confirmations.ask("alice");
        clock.advance(Duration.ofSeconds(31));

        assertThat(confirmations.confirm("alice")).isFalse();
    }

    @Test
    void anotherSenderCannotConfirm() {
        confirmations.ask("alice");

        assertThat(confirmations.confirm("bob")).isFalse();
        assertThat(confirmations.confirm("alice")).isTrue();
    }

    @Test
    void confirmingWithoutAskingFails() {
        assertThat(confirmations.confirm("alice")).isFalse();
    }

    @Test
    void aConfirmationWorksOnlyOnce() {
        confirmations.ask("alice");

        assertThat(confirmations.confirm("alice")).isTrue();
        assertThat(confirmations.confirm("alice")).isFalse();
    }

    @Test
    void askingAgainRestartsTheWindow() {
        confirmations.ask("alice");
        clock.advance(Duration.ofSeconds(25));
        confirmations.ask("alice");
        clock.advance(Duration.ofSeconds(25));

        assertThat(confirmations.confirm("alice")).isTrue();
    }
}
