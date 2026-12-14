package de.kreiscraft.modules.api.stats;

import io.papermc.paper.advancement.AdvancementDisplay;
import java.time.Clock;
import java.util.Locale;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Turns deaths, PvP kills and announced advancements into {@link NewActivityEvent}s on the main
 * thread and hands them to {@code sink} (normally {@link StatsService#eventOccurred}), which
 * stores them off-thread. Nothing here touches the database.
 */
public final class EventRecorder implements Listener {

    static final String BARE_HANDS = "their bare hands";

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final Consumer<NewActivityEvent> sink;
    private final Clock clock;

    public EventRecorder(Consumer<NewActivityEvent> sink, Clock clock) {
        this.sink = sink;
        this.clock = clock;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getPlayer();
        long at = clock.millis();
        DamageSource source = event.getDamageSource();
        Entity cause = source == null ? null : source.getCausingEntity();
        String causeKey = source == null || source.getDamageType() == null ? null
                : source.getDamageType().getKey().getKey();
        sink.accept(new NewActivityEvent(ActivityEvent.DEATH, at, victim.getUniqueId(), null,
                withoutName(victim, event.deathMessage()),
                new EventData(causeKey, cause == null ? null : cause.getName(), null, null)));

        Player killer = victim.getKiller();
        if (killer != null && !killer.getUniqueId().equals(victim.getUniqueId())) {
            String weapon = weaponOf(killer);
            sink.accept(new NewActivityEvent(ActivityEvent.PVP_KILL, at, killer.getUniqueId(), victim.getUniqueId(),
                    "slew " + victim.getName() + " with " + weapon, new EventData(null, null, weapon, null)));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        if (event.message() == null) {
            return;
        }
        AdvancementDisplay display = event.getAdvancement().getDisplay();
        if (display == null) {
            return;
        }
        String title = PLAIN.serialize(display.title());
        String frame = display.frame().name().toLowerCase(Locale.ROOT);
        String text = switch (display.frame()) {
            case TASK -> "has made the advancement " + title;
            case GOAL -> "has reached the goal " + title;
            case CHALLENGE -> "has completed the challenge " + title;
        };
        Player player = event.getPlayer();
        sink.accept(new NewActivityEvent(ActivityEvent.ADVANCEMENT, clock.millis(), player.getUniqueId(), null, text,
                new EventData(null, null, null,
                        new ActivityEvent.Advancement(event.getAdvancement().getKey().getKey(), title, frame))));
    }

    private static String weaponOf(Player killer) {
        ItemStack item = killer.getInventory().getItemInMainHand();
        return item == null || item.isEmpty() ? BARE_HANDS : PLAIN.serialize(item.effectiveName());
    }

    /** The death message without the victim's name, which the website puts in front. */
    private static String withoutName(Player victim, Component message) {
        if (message == null) {
            return "died";
        }
        String text = PLAIN.serialize(message);
        Component display = victim.displayName();
        for (String name : new String[] {victim.getName(), display == null ? null : PLAIN.serialize(display)}) {
            if (name != null && text.startsWith(name + " ")) {
                return text.substring(name.length() + 1);
            }
        }
        return text;
    }
}
