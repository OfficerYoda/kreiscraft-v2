package de.kreiscraft.modules.reboot;

import de.kreiscraft.core.event.PriorityListener;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

public final class RebootListener implements PriorityListener {

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String msg = event.getMessage();
        int space = msg.indexOf(' ');
        int cmdLen = space < 0 ? msg.length() : space;

        if (matchesCommand(msg, cmdLen, "/stop")
                || matchesCommand(msg, cmdLen, "/restart")
                || matchesCommand(msg, cmdLen, "/spigot:restart")
                || matchesCommand(msg, cmdLen, "/minecraft:stop")) {
            event.setMessage("/reboot");
        }
    }

    private static boolean matchesCommand(String msg, int cmdLen, String target) {
        return cmdLen == target.length() && msg.regionMatches(true, 0, target, 0, cmdLen);
    }
}
