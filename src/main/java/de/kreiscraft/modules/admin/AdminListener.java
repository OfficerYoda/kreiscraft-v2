package de.kreiscraft.modules.admin;

import de.kreiscraft.core.event.PriorityListener;
import de.kreiscraft.core.message.MessageService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

public final class AdminListener implements PriorityListener {

    private static final String SEED_COMMAND = "/seed";
    private static final String MINECRAFT_SEED_COMMAND = "/minecraft:seed";

    private final MessageService messages;

    public AdminListener(MessageService messages) {
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (isBlockedSeedCommand(event.getMessage())) {
            event.setCancelled(true);
            messages.send(event.getPlayer(), "admin.seed-blocked");
        }
    }

    private static boolean isBlockedSeedCommand(String message) {
        int space = message.indexOf(' ');
        int length = space < 0 ? message.length() : space;
        if (length == SEED_COMMAND.length()) {
            return message.regionMatches(true, 0, SEED_COMMAND, 0, length);
        }
        if (length == MINECRAFT_SEED_COMMAND.length()) {
            return message.regionMatches(true, 0, MINECRAFT_SEED_COMMAND, 0, length);
        }
        return false;
    }
}
