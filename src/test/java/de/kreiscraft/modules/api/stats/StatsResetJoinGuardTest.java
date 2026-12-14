package de.kreiscraft.modules.api.stats;

import static org.assertj.core.api.Assertions.assertThat;

import de.kreiscraft.testsupport.RecordingMessageService;
import java.net.InetAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class StatsResetJoinGuardTest {

    private final AtomicBoolean blocked = new AtomicBoolean();
    private final StatsResetJoinGuard guard = new StatsResetJoinGuard(blocked::get, new RecordingMessageService());

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private AsyncPlayerPreLoginEvent login() {
        return new AsyncPlayerPreLoginEvent("Alice", InetAddress.getLoopbackAddress(), UUID.randomUUID());
    }

    @Test
    void kicksNewLoginsWhileTheResetIsWiping() {
        blocked.set(true);
        AsyncPlayerPreLoginEvent event = login();

        guard.onPreLogin(event);

        assertThat(event.getLoginResult()).isEqualTo(AsyncPlayerPreLoginEvent.Result.KICK_OTHER);
        assertThat(PlainTextComponentSerializer.plainText().serialize(event.kickMessage()))
                .isEqualTo("api.stats-reset-kick");
    }

    @Test
    void letsPlayersInOtherwise() {
        AsyncPlayerPreLoginEvent event = login();

        guard.onPreLogin(event);

        assertThat(event.getLoginResult()).isEqualTo(AsyncPlayerPreLoginEvent.Result.ALLOWED);
    }
}
