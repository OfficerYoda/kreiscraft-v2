package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.function.Supplier;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;

/** Revokes every awarded advancement criterion of an online player. Call on the main thread. */
final class OnlineAdvancementWiper {

    private final Supplier<Iterator<Advancement>> advancements;

    OnlineAdvancementWiper(Supplier<Iterator<Advancement>> advancements) {
        this.advancements = advancements;
    }

    void wipe(Player player) {
        Iterator<Advancement> all = advancements.get();
        while (all.hasNext()) {
            Advancement advancement = all.next();
            AdvancementProgress progress = player.getAdvancementProgress(advancement);
            for (String criterion : new ArrayList<>(progress.getAwardedCriteria())) {
                progress.revokeCriteria(criterion);
            }
        }
    }
}
