package de.kreiscraft.modules.api.stats;

import de.kreiscraft.core.event.PriorityListener;
import de.kreiscraft.core.message.MessageService;
import java.util.function.BooleanSupplier;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

/** Turns players away at login while a stats reset is wiping data. */
final class StatsResetJoinGuard implements PriorityListener {

    private final BooleanSupplier blocked;
    private final MessageService messages;

    StatsResetJoinGuard(BooleanSupplier blocked, MessageService messages) {
        this.blocked = blocked;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (blocked.getAsBoolean()) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, messages.render("api.stats-reset-kick"));
        }
    }
}
