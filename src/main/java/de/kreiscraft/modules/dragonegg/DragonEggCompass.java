package de.kreiscraft.modules.dragonegg;

import de.kreiscraft.core.message.MessageService;
import java.util.Objects;
import java.util.function.LongSupplier;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.persistence.PersistentDataType;

public final class DragonEggCompass {
    public static final NamespacedKey KEY = new NamespacedKey("kreiscraft", "dragon_egg_compass");
    private final Server server;
    private final DragonEggTracker tracker;
    private final MessageService messages;
    private final LongSupplier now;

    public DragonEggCompass(Server server, DragonEggTracker tracker, MessageService messages, LongSupplier now) {
        this.server = server;
        this.tracker = tracker;
        this.messages = messages;
        this.now = now;
    }

    public ShapelessRecipe recipe() {
        ItemStack result = new ItemStack(Material.COMPASS);
        result.editMeta(meta -> {
            meta.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, (byte) 1);
            meta.displayName(messages.render("dragon-egg.compass-name"));
        });
        update(result);
        return new ShapelessRecipe(KEY, result).addIngredient(Material.COMPASS).addIngredient(Material.DRAGON_HEAD);
    }

    public boolean isTrackingCompass(ItemStack item) {
        return item != null && item.getType() == Material.COMPASS && item.hasItemMeta()
                && item.getPersistentDataContainer().has(KEY, PersistentDataType.BYTE);
    }

    public boolean update(ItemStack item) {
        if (!isTrackingCompass(item)) {
            return false;
        }
        return applyTarget(item, resolveTarget());
    }

    private Location resolveTarget() {
        Location target = tracker.ping().map(p -> p.position().location(server)).orElse(null);
        if (target == null && !server.getWorlds().isEmpty()) {
            var world = server.getWorlds().getFirst();
            // An out-of-bounds lodestone makes the client spin, even in the Overworld.
            target = new Location(world, 0, world.getMinHeight() - 1, 0);
        }
        return target;
    }

    private static boolean applyTarget(ItemStack item, Location target) {
        CompassMeta meta = (CompassMeta) item.getItemMeta();
        if (!Objects.equals(meta.getLodestone(), target) || meta.isLodestoneTracked()
                || !meta.hasEnchantmentGlintOverride() || !meta.getEnchantmentGlintOverride()) {
            meta.setLodestone(target);
            meta.setLodestoneTracked(false);
            meta.setEnchantmentGlintOverride(true);
            item.setItemMeta(meta);
            return true;
        }
        return false;
    }

    public void report(Player player, ItemStack item) {
        if (!isTrackingCompass(item)) {
            return;
        }
        update(item);
        var ping = tracker.ping();
        if (ping.isEmpty()) {
            player.sendActionBar(messages.renderFor(player, "dragon-egg.unavailable"));
            return;
        }
        var target = ping.orElseThrow();
        long elapsed = Math.max(0, now.getAsLong() - target.sampledAt());
        long remaining = Math.max(0, tracker.pingInterval().toMillis() - elapsed);
        long seconds = (remaining + 999) / 1000;
        if (!target.position().world().equals(player.getWorld().getUID().toString())) {
            player.sendActionBar(messages.renderFor(player, "dragon-egg.dimension", "dimension",
                    target.position().dimension(), "seconds", seconds));
        } else {
            player.sendActionBar(messages.renderFor(player, "dragon-egg.ping", "distance",
                    Math.round(player.getLocation().distance(target.position().location(server))),
                    "seconds", seconds));
        }
    }

    void rejectEnderChest(Player player) {
        messages.send(player, "dragon-egg.ender-chest-blocked");
    }

    public void updateInventory(Player player) {
        var inventory = player.getInventory();
        Location target = null;
        boolean resolved = false;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (isTrackingCompass(item)) {
                if (!resolved) {
                    target = resolveTarget();
                    resolved = true;
                }
                if (applyTarget(item, target)) {
                    inventory.setItem(slot, item);
                }
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (isTrackingCompass(cursor)) {
            if (!resolved) {
                target = resolveTarget();
            }
            if (applyTarget(cursor, target)) {
                player.setItemOnCursor(cursor);
            }
        }
    }
}
