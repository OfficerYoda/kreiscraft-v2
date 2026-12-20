package de.kreiscraft.modules.motd;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/** Shows a random configured MOTD on every server-list ping. */
public final class MotdListener implements Listener {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private final Supplier<MotdConfig> config;
    private final RandomGenerator random;
    private volatile Cache cache;

    public MotdListener(Supplier<MotdConfig> config, RandomGenerator random) {
        this.config = config;
        this.random = random;
    }

    @EventHandler
    public void onPing(PaperServerListPingEvent event) {
        pick().ifPresent(event::motd);
    }

    /** A random configured entry, or empty to keep the vanilla MOTD. */
    Optional<Component> pick() {
        List<String> messages = config.get().messages();
        if (messages.isEmpty()) {
            if (cache != null) {
                cache = null;
            }
            return Optional.empty();
        }
        Component[] parsed = parsedFor(messages);
        return Optional.of(parsed[random.nextInt(parsed.length)]);
    }

    private Component[] parsedFor(List<String> messages) {
        Cache snapshot = cache;
        if (snapshot != null && snapshot.raw() == messages) {
            return snapshot.parsed();
        }
        Component[] parsed = new Component[messages.size()];
        for (int i = 0; i < messages.size(); i++) {
            parsed[i] = MINI_MESSAGE.deserialize(messages.get(i));
        }
        cache = new Cache(messages, parsed);
        return parsed;
    }

    private record Cache(List<String> raw, Component[] parsed) {
    }
}
