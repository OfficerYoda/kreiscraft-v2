package de.kreiscraft.modules.dragonegg;

import de.kreiscraft.modules.dragonegg.DragonEggData.Custody;
import de.kreiscraft.shared.inventory.ItemContents;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/** Single-egg identity and Activity Data; all calls run on the server thread. */
public final class DragonEggTracker {
    public static final NamespacedKey EGG_KEY = new NamespacedKey("kreiscraft", "tracked_dragon_egg");
    private static final Set<Material> BUNDLES = bundleMaterials();
    private final Server server;
    private final DragonEggData data;
    private final LongSupplier now;
    private final Supplier<Duration> pingInterval;
    private String cachedCarrierKey;
    private UUID cachedCarrierUuid;

    private static Set<Material> bundleMaterials() {
        EnumSet<Material> bundles = EnumSet.noneOf(Material.class);
        for (Material material : Material.values()) {
            if (material == Material.BUNDLE || material.name().endsWith("_BUNDLE")) {
                bundles.add(material);
            }
        }
        return bundles;
    }

    static boolean mayContainEgg(ItemStack item) {
        if (item == null || item.getAmount() == 0) {
            return false;
        }
        Material type = item.getType();
        if (type == Material.DRAGON_EGG) {
            return true;
        }
        return !type.isAir() && item.hasItemMeta() && (type.isBlock() || BUNDLES.contains(type));
    }

    static boolean containsDragonEgg(ItemStack item) {
        if (!mayContainEgg(item)) {
            return false;
        }
        return item.getType() == Material.DRAGON_EGG || ItemContents.containsDragonEgg(item);
    }

    private UUID carrierUuid(String carrier) {
        if (carrier == null) {
            return null;
        }
        if (!carrier.equals(cachedCarrierKey)) {
            cachedCarrierKey = carrier;
            cachedCarrierUuid = UUID.fromString(carrier);
        }
        return cachedCarrierUuid;
    }

    private static boolean sameCustody(DragonEggData.State state, Custody custody, String holder, Position location) {
        if (state.kind != custody || !Objects.equals(state.carrier, holder)
                || !Objects.equals(state.position, location)) {
            return false;
        }
        return (custody == Custody.PLAYER && Objects.equals(holder, state.offlineCarrier))
                || (state.offlineCarrier == null && state.logoutPosition == null && state.offlineDeadline == 0);
    }

    private static boolean isPositionInChunk(Position position, Chunk chunk) {
        return position != null
                && ((int) Math.floor(position.x()) >> 4) == chunk.getX()
                && ((int) Math.floor(position.z()) >> 4) == chunk.getZ()
                && position.world().equals(chunk.getWorld().getUID().toString());
    }

    public DragonEggTracker(Server server, DragonEggData data, LongSupplier now) {
        this(server, data, now, () -> Duration.ofMinutes(1));
    }

    public DragonEggTracker(Server server, DragonEggData data, LongSupplier now, Supplier<Duration> pingInterval) {
        this.server = server;
        this.data = data;
        this.now = now;
        this.pingInterval = pingInterval;
    }

    public boolean isTrackedEgg(ItemStack item) {
        return item != null && item.getType() == Material.DRAGON_EGG && item.hasItemMeta()
                && matchesIdentity(item.getPersistentDataContainer().get(EGG_KEY, PersistentDataType.STRING));
    }

    public boolean containsTrackedEgg(ItemStack item) {
        if (!hasActiveIdentity() || !mayContainEgg(item)) {
            return false;
        }
        if (item.getType() == Material.DRAGON_EGG) {
            return isTrackedEgg(item);
        }
        return ItemContents.any(item, this::isTrackedEgg);
    }

    public boolean claimContained(ItemStack item) {
        if (data.get().returnJournal != null || !mayContainEgg(item)) {
            return false;
        }
        if (item.getType() == Material.DRAGON_EGG) {
            return isTrackedEgg(item) || (!claimed() && claim(item));
        }
        return containsTrackedEgg(item) || (!claimed() && ItemContents.editFirst(item, this::claim));
    }

    public boolean claim(ItemStack item) {
        if (isTrackedEgg(item)) {
            return data.get().kind != Custody.DESTROYED;
        }
        if (item == null || item.getType() != Material.DRAGON_EGG || item.getAmount() != 1
                || data.get().eggId != null) {
            return false;
        }
        data.update(s -> s.eggId = UUID.randomUUID().toString());
        item.editMeta(
                meta -> meta.getPersistentDataContainer().set(EGG_KEY, PersistentDataType.STRING, data.get().eggId));
        return true;
    }

    public boolean claimed() {
        return data.get().eggId != null;
    }

    boolean hasActiveIdentity() {
        var state = data.get();
        return state.eggId != null && state.kind != Custody.DESTROYED;
    }

    boolean isDestroyed() {
        return data.get().kind == Custody.DESTROYED;
    }

    Custody custody() {
        return data.get().kind;
    }

    boolean hasTrackedBlock() {
        return data.get().kind == Custody.BLOCK;
    }

    boolean isTrackedPlayer(Entity player) {
        var state = data.get();
        return state.kind == Custody.PLAYER && player.getUniqueId().equals(carrierUuid(state.carrier));
    }

    boolean isTrackedContainerBlock(Block block) {
        var state = data.get();
        if (state.kind != Custody.CONTAINER || state.position == null) {
            return false;
        }
        var pos = state.position;
        return block.getX() == pos.x() && block.getY() == pos.y() && block.getZ() == pos.z()
                && pos.world().equals(block.getWorld().getUID().toString());
    }

    boolean shouldScanChunkContainers(Chunk chunk) {
        var state = data.get();
        if (state.returnJournal != null || state.kind == Custody.DESTROYED) {
            return false;
        }
        if (state.eggId == null || state.kind == Custody.NONE || state.kind == Custody.UNKNOWN) {
            return true;
        }
        return state.kind == Custody.CONTAINER && isPositionInChunk(state.position, chunk);
    }

    public boolean matchesIdentity(String id) {
        var state = data.get();
        return id != null && id.equals(state.eggId) && state.kind != Custody.DESTROYED;
    }

    public boolean claimBlock(Block block) {
        if (block.getType() != Material.DRAGON_EGG || claimed()) {
            return isTrackedBlock(block);
        }
        data.update(s -> s.eggId = UUID.randomUUID().toString());
        trackBlock(block);
        return true;
    }

    public boolean isTrackedBlock(Block block) {
        var state = data.get();
        if (state.kind != Custody.BLOCK || state.position == null || block.getType() != Material.DRAGON_EGG) {
            return false;
        }
        var pos = state.position;
        return block.getX() == pos.x() && block.getY() == pos.y() && block.getZ() == pos.z()
                && Position.of(block.getLocation()).equals(pos);
    }

    public void trackBlock(Block block) {
        var state = data.get();
        if (state.eggId == null || state.kind == Custody.DESTROYED || state.returnJournal != null) {
            return;
        }
        Position pos = Position.of(block.getLocation());
        if (sameCustody(state, Custody.BLOCK, null, pos)) {
            return;
        }
        data.update(s -> moveTo(s, Custody.BLOCK, null, pos));
    }

    public void destroy() {
        var state = data.get();
        if (state.returnJournal != null
                || (sameCustody(state, Custody.DESTROYED, null, null) && state.sampledPosition == null)) {
            return;
        }
        data.update(s -> {
            moveTo(s, Custody.DESTROYED, null, null);
            s.sampledPosition = null;
        });
    }

    public boolean isTrackedEntity(Entity entity) {
        var state = data.get();
        return (state.kind == Custody.ITEM || state.kind == Custody.FALLING
                || state.kind == Custody.INVENTORY_ENTITY)
                && entity.getUniqueId().equals(carrierUuid(state.carrier));
    }

    public void trackItem(Item item) {
        trackItem(item, item.getItemStack());
    }

    void trackItem(Item item, ItemStack stack) {
        if (claimContained(stack)) {
            // Bukkit returns a copy on some implementations; persist the marked stack explicitly.
            item.setItemStack(stack);
            trackEntity(item, Custody.ITEM);
        }
    }

    public void trackFalling(FallingBlock falling) {
        falling.getPersistentDataContainer().set(EGG_KEY, PersistentDataType.STRING, data.get().eggId);
        trackEntity(falling, Custody.FALLING);
    }

    public void mark(ItemStack egg) {
        if (egg != null && egg.getType() == Material.DRAGON_EGG && hasActiveIdentity()) {
            egg.editMeta(meta -> meta.getPersistentDataContainer().set(EGG_KEY, PersistentDataType.STRING,
                    data.get().eggId));
        }
    }

    private void trackEntity(Entity entity, Custody kind) {
        var state = data.get();
        if (state.returnJournal != null) {
            return;
        }
        String carrier = entity.getUniqueId().equals(carrierUuid(state.carrier))
                ? state.carrier
                : entity.getUniqueId().toString();
        Position pos = Position.of(entity.getLocation());
        if (sameCustody(state, kind, carrier, pos)) {
            return;
        }
        data.update(s -> moveTo(s, kind, carrier, pos));
    }

    public void rememberEntity(Entity entity) {
        if (isTrackedEntity(entity)) {
            trackEntity(entity, data.get().kind);
        }
    }

    public void entitiesLoaded(Chunk chunk, List<Entity> entities) {
        var s = data.get();
        if ((s.kind == Custody.ITEM || s.kind == Custody.FALLING || s.kind == Custody.INVENTORY_ENTITY)
                && isPositionInChunk(s.position, chunk)
                && entities.stream().noneMatch(this::isTrackedEntity)) {
            unavailable();
        }
    }

    /** Identity remains recoverable, but no location is asserted while custody is unknown. */
    public void unavailable() {
        var state = data.get();
        if (state.kind != Custody.DESTROYED && state.returnJournal == null
                && !sameCustody(state, Custody.UNKNOWN, null, null)) {
            data.update(s -> moveTo(s, Custody.UNKNOWN, null, null));
        }
    }

    public boolean holdsTrackedEgg(Player player) {
        if (!hasActiveIdentity()) {
            return false;
        }
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (containsTrackedEgg(inventory.getItem(slot))) {
                return true;
            }
        }
        return containsTrackedEgg(player.getItemOnCursor());
    }

    public void trackHolder(Player player) {
        var state = data.get();
        if (state.eggId == null || state.kind == Custody.DESTROYED || state.returnJournal != null) {
            return;
        }
        String carrier = player.getUniqueId().equals(carrierUuid(state.carrier))
                ? state.carrier
                : player.getUniqueId().toString();
        Position pos = Position.of(player.getLocation());
        long timestamp = now.getAsLong();
        if (sameCustody(state, Custody.PLAYER, carrier, pos) && state.offlineDeadline == 0
                && state.offlineCarrier == null && state.logoutPosition == null
                && state.lastOnlineAt == timestamp) {
            return;
        }
        data.update(s -> {
            moveTo(s, Custody.PLAYER, carrier, pos);
            s.clearDeadline();
            s.lastOnlineAt = timestamp;
        });
    }

    /** Observe live inventories, using the actual chest half rather than the double-chest midpoint. */
    public boolean observeInventory(Inventory inventory) {
        if (inventory instanceof DoubleChestInventory chest) {
            return observeInventory(chest.getLeftSide()) || observeInventory(chest.getRightSide());
        }
        var state = data.get();
        if (state.kind == Custody.DESTROYED || state.returnJournal != null
                || inventory.getType() == InventoryType.ENDER_CHEST) {
            return false;
        }
        Location location = null;
        boolean locationChecked = false;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!mayContainEgg(stack)) {
                continue;
            }
            if (!locationChecked) {
                location = inventoryLocation(inventory);
                if (location == null) {
                    return false;
                }
                locationChecked = true;
            }
            if (claimContained(stack)) {
                inventory.setItem(slot, stack);
                trackInventoryAt(inventory, location);
                return true;
            }
        }
        return false;
    }

    /** Accepted pickup events transfer custody before Bukkit removes the item entity. */
    public void trackInventory(Inventory inventory) {
        var state = data.get();
        if (state.eggId == null || state.kind == Custody.DESTROYED || state.returnJournal != null) {
            return;
        }
        Location location = inventoryLocation(inventory);
        if (location == null) {
            return;
        }
        trackInventoryAt(inventory, location);
    }

    private void trackInventoryAt(Inventory inventory, Location location) {
        var state = data.get();
        if (state.eggId == null || state.kind == Custody.DESTROYED || state.returnJournal != null) {
            return;
        }
        var holder = inventory.getHolder();
        if (holder instanceof Player player) {
            trackHolder(player);
        } else if (holder instanceof Entity entity) {
            trackEntity(entity, Custody.INVENTORY_ENTITY);
        } else {
            Position pos = Position.of(location);
            if (!sameCustody(state, Custody.CONTAINER, null, pos)) {
                data.update(s -> moveTo(s, Custody.CONTAINER, null, pos));
            }
        }
    }

    /** Used inside one Activity Data update, including durable return completion. */
    void moveTo(DragonEggData.State state, Custody custody, String holder, Position location) {
        state.kind = custody;
        state.carrier = holder;
        state.position = location;
        if (custody != Custody.PLAYER || !Objects.equals(holder, state.offlineCarrier)) {
            state.clearDeadline();
        }
    }

    public void refresh() {
        var state = data.get();
        if (state.kind == Custody.DESTROYED || state.returnJournal != null) {
            return;
        }
        for (Player player : server.getOnlinePlayers()) {
            if (observePlayer(player)) {
                return;
            }
        }
        state = data.get();
        if (state.kind == Custody.PLAYER) {
            Player player = server.getPlayer(carrierUuid(state.carrier));
            if (player != null) {
                unavailable();
            }
        } else if (state.kind == Custody.CONTAINER) {
            Location location = state.position.location(server);
            if (location != null
                    && location.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) {
                var blockState = location.getBlock().getState();
                if (!(blockState instanceof Container container) || !observeInventory(containerInventory(container))) {
                    unavailable();
                }
            }
        } else if (state.kind == Custody.INVENTORY_ENTITY) {
            Entity entity = server.getEntity(carrierUuid(state.carrier));
            if (entity instanceof InventoryHolder holder && !observeInventory(holder.getInventory())) {
                unavailable();
            }
        } else if (state.kind == Custody.ITEM || state.kind == Custody.FALLING) {
            Entity entity = server.getEntity(carrierUuid(state.carrier));
            if (entity != null) {
                trackEntity(entity, state.kind);
            }
            // Absence is not destruction: entity chunks may be unloaded or not loaded yet.
        } else if (state.kind == Custody.BLOCK) {
            Location location = state.position.location(server);
            if (location != null
                    && location.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)
                    && location.getBlock().getType() != Material.DRAGON_EGG) {
                destroy();
            }
        }
    }

    public static Inventory containerInventory(Container container) {
        return container instanceof org.bukkit.block.Chest chest ? chest.getBlockInventory() : container.getInventory();
    }

    private static Location inventoryLocation(Inventory inventory) {
        var holder = inventory.getHolder();
        Location location = holder instanceof org.bukkit.block.BlockState block
                ? (block.isPlaced() ? block.getLocation() : null)
                : inventory.getLocation();
        if (location != null && !(holder instanceof Entity)
                && (location.getWorld() == null || !(location.getBlock().getState() instanceof Container live)
                        || (!containerInventory(live).equals(inventory) && !live.getInventory().equals(inventory)))) {
            // Paper may clear a broken container's owner while its detached view keeps location/contents.
            return null;
        }
        return location;
    }

    public boolean observePlayer(Player player) {
        var state = data.get();
        if (state.returnJournal != null || state.kind == Custody.DESTROYED) {
            return false;
        }
        if (state.eggId == null) {
            var inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                ItemStack item = inventory.getItem(slot);
                if (claimContained(item)) {
                    inventory.setItem(slot, item);
                    trackHolder(player);
                    return true;
                }
            }
            ItemStack cursor = player.getItemOnCursor();
            if (claimContained(cursor)) {
                player.setItemOnCursor(cursor);
                trackHolder(player);
                return true;
            }
            return false;
        }
        if (holdsTrackedEgg(player)) {
            trackHolder(player);
            return true;
        }
        return false;
    }

    public void sample() {
        refresh();
        recordSample();
    }

    void recordSample() {
        var state = data.get();
        if (state.position != null
                && (state.sampledPosition == null
                        || now.getAsLong() - state.sampledAt >= pingInterval.get().toMillis())) {
            data.update(s -> {
                s.sampledPosition = s.position;
                s.sampledAt = now.getAsLong();
            });
        }
    }

    public Optional<Ping> ping() {
        var state = data.get();
        return state.kind == Custody.DESTROYED || state.position == null || state.sampledPosition == null
                ? Optional.empty()
                : Optional.of(new Ping(state.sampledPosition, state.sampledAt));
    }

    public Duration pingInterval() {
        return pingInterval.get();
    }

    @ConfigSerializable
    public record Position(String world, String dimension, double x, double y, double z) {
        public static Position of(Location location) {
            return new Position(location.getWorld().getUID().toString(), location.getWorld().getKey().toString(),
                    location.getX(), location.getY(), location.getZ());
        }

        public Location location(Server server) {
            var loadedWorld = server.getWorld(UUID.fromString(world));
            return loadedWorld == null ? null : new Location(loadedWorld, x, y, z);
        }
    }

    public record Ping(Position position, long sampledAt) {
    }
}
