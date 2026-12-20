package de.kreiscraft.modules.dragonegg;

import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.modules.dragonegg.DragonEggData.Custody;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

public final class DragonEggListener implements Listener {
    private final Server server;
    private final DragonEggTracker tracker;
    private final DragonEggCompass compass;
    private final Scheduler scheduler;
    private final Set<Inventory> pendingInventories = Collections.newSetFromMap(new IdentityHashMap<>());
    private BlockData dragonEggData;
    private Location pendingDrop;
    private boolean refreshScheduled;
    private boolean active = true;

    public DragonEggListener(Server server, DragonEggTracker tracker, DragonEggCompass compass, Scheduler scheduler) {
        this.server = server;
        this.tracker = tracker;
        this.compass = compass;
        this.scheduler = scheduler;
    }

    private BlockData dragonEggData() {
        if (dragonEggData == null) {
            dragonEggData = Material.DRAGON_EGG.createBlockData();
        }
        return dragonEggData;
    }

    public void start() {
        server.getOnlinePlayers().forEach(tracker::observePlayer);
        server.getWorlds().forEach(world -> {
            world.getEntities().forEach(this::discoverEntity);
            for (Chunk chunk : world.getLoadedChunks()) {
                discoverChunk(chunk);
                if (chunk.isEntitiesLoaded()) {
                    tracker.entitiesLoaded(chunk, List.of(chunk.getEntities()));
                }
            }
        });
    }

    public void stop() {
        active = false;
        refreshScheduled = false;
        pendingInventories.clear();
    }

    private void discoverEntity(Entity entity) {
        if (entity instanceof Item item) {
            discoverItem(item, item.getItemStack());
        } else if (entity instanceof FallingBlock falling) {
            if (tracker.hasActiveIdentity()) {
                String id = falling.getPersistentDataContainer().get(DragonEggTracker.EGG_KEY,
                        PersistentDataType.STRING);
                if (tracker.matchesIdentity(id)) {
                    tracker.trackFalling(falling);
                }
            }
        } else if (entity instanceof InventoryHolder holder && !tracker.isDestroyed()) {
            tracker.observeInventory(holder.getInventory());
        }
    }

    private void discoverItem(Item item, ItemStack stack) {
        tracker.trackItem(item, stack);
        if (compass.isTrackingCompass(stack) && compass.update(stack)) {
            item.setItemStack(stack);
        }
    }

    private void discoverChunk(Chunk chunk) {
        if (!tracker.shouldScanChunkContainers(chunk)) {
            return;
        }
        // ponytail: discover loaded tile inventories on lifecycle/transfer events, never load chunks or scan worlds each tick.
        for (var state : chunk.getTileEntities()) {
            if (state instanceof org.bukkit.block.Container container
                    && tracker.observeInventory(DragonEggTracker.containerInventory(container))) {
                return;
            }
        }
        if (tracker.claimed() || !chunk.contains(dragonEggData())) {
            return;
        }
        // ponytail: only the first egg-containing loaded chunk is scanned, not the whole world.
        for (int y = chunk.getWorld().getMinHeight(); y < chunk.getWorld().getMaxHeight(); y++) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    if (tracker.claimBlock(chunk.getBlock(x, y, z))) {
                        return;
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        ItemStack hand = event.getItemInHand();
        if (hand.getType() == Material.DRAGON_EGG) {
            if (tracker.claim(hand)) {
                tracker.trackBlock(event.getBlockPlaced());
            }
            return;
        }
        if (DragonEggTracker.containsDragonEgg(hand)) {
            Block placed = event.getBlockPlaced();
            later(() -> {
                if (placed.getState() instanceof org.bukkit.block.Container container) {
                    tracker.observeInventory(DragonEggTracker.containerInventory(container));
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(BlockFromToEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.DRAGON_EGG) {
            return;
        }
        if (tracker.isTrackedBlock(block) || tracker.claimBlock(block)) {
            tracker.trackBlock(event.getToBlock());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFalling(EntityChangeBlockEvent event) {
        Material to = event.getTo();
        if (to != Material.AIR && to != Material.DRAGON_EGG) {
            return;
        }
        if (!(event.getEntity() instanceof FallingBlock falling)) {
            return;
        }
        if (to == Material.AIR) {
            Block block = event.getBlock();
            if (block.getType() == Material.DRAGON_EGG
                    && (tracker.isTrackedBlock(block) || tracker.claimBlock(block))) {
                tracker.trackFalling(falling);
            }
        } else if (tracker.isTrackedEntity(falling)) {
            tracker.trackBlock(event.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDrop(EntityDropItemEvent event) {
        if (event.getEntity() instanceof FallingBlock && tracker.isTrackedEntity(event.getEntity())) {
            ItemStack stack = event.getItemDrop().getItemStack();
            if (stack.getType() == Material.DRAGON_EGG) {
                tracker.mark(stack);
                event.getItemDrop().setItemStack(stack);
                tracker.trackItem(event.getItemDrop(), stack);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() == Material.DRAGON_EGG) {
            if (tracker.isTrackedBlock(block) || tracker.claimBlock(block)) {
                if (!event.isDropItems() || event.getPlayer().getGameMode() == GameMode.CREATIVE) {
                    tracker.destroy();
                } else {
                    awaitDrop(block);
                }
            }
            scheduleRefresh();
            return;
        }
        if (tracker.isTrackedContainerBlock(block)) {
            scheduleRefresh();
        }
    }

    private void awaitDrop(Block block) {
        Location origin = block.getLocation();
        pendingDrop = origin;
        tracker.unavailable();
        scheduler.runLater(Duration.ofMillis(50), () -> {
            if (active && Objects.equals(pendingDrop, origin)) {
                pendingDrop = null;
                tracker.destroy();
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(ItemSpawnEvent event) {
        Item item = event.getEntity();
        ItemStack stack = item.getItemStack();
        // ponytail: correlate vanilla block drops only within their source block and tick;
        // use a source-aware drop event if Paper adds one for pistons/explosions.
        if (pendingDrop != null && stack.getType() == Material.DRAGON_EGG
                && pendingDrop.getWorld().equals(item.getWorld())) {
            Location spawnedAt = item.getLocation();
            if (pendingDrop.getBlockX() == spawnedAt.getBlockX()
                    && pendingDrop.getBlockY() == spawnedAt.getBlockY()
                    && pendingDrop.getBlockZ() == spawnedAt.getBlockZ()) {
                tracker.mark(stack);
                item.setItemStack(stack);
                pendingDrop = null;
            }
        }
        discoverItem(item, stack);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!tracker.hasActiveIdentity()) {
            return;
        }
        if (tracker.containsTrackedEgg(event.getItem().getItemStack())) {
            if (event.getEntity() instanceof Player player && event.getRemaining() == 0) {
                tracker.trackHolder(player);
            } else {
                tracker.unavailable();
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMerge(ItemMergeEvent event) {
        if (tracker.isTrackedEntity(event.getEntity())) {
            tracker.trackItem(event.getTarget());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRemove(EntityRemoveEvent event) {
        if (!tracker.isTrackedEntity(event.getEntity())) {
            return;
        }
        if (event.getCause() == EntityRemoveEvent.Cause.UNLOAD
                || event.getCause() == EntityRemoveEvent.Cause.PLAYER_QUIT) {
            tracker.rememberEntity(event.getEntity());
        } else {
            tracker.destroy();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        if (!tracker.hasTrackedBlock()) {
            return;
        }
        for (Block block : event.blockList()) {
            if (tracker.isTrackedBlock(block)) {
                awaitDrop(block);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        if (!tracker.hasTrackedBlock()) {
            return;
        }
        for (Block block : event.blockList()) {
            if (tracker.isTrackedBlock(block)) {
                awaitDrop(block);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        pistonDrop(event.getBlock(), event.getDirection(), event.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        pistonDrop(event.getBlock(), event.getDirection(), event.getBlocks());
    }

    private void pistonDrop(Block piston, BlockFace direction, List<Block> moved) {
        if (!tracker.hasTrackedBlock()) {
            return;
        }
        // Destroyed blocks are not necessarily in Bukkit's moved-block list.
        Block front = piston.getRelative(direction);
        if (tracker.isTrackedBlock(front)) {
            awaitDrop(front);
            return;
        }
        for (Block block : moved) {
            if (tracker.isTrackedBlock(block)) {
                awaitDrop(block);
                return;
            }
            Block destination = block.getRelative(direction);
            if (tracker.isTrackedBlock(destination)) {
                awaitDrop(destination);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof Player player && tracker.holdsTrackedEgg(player)
                && !event.getDrops().stream().anyMatch(tracker::containsTrackedEgg)) {
            // Keep-inventory deaths retain the egg; otherwise no drop means it was destroyed.
            scheduler.runLater(Duration.ofMillis(50), () -> {
                if (active && !tracker.holdsTrackedEgg(player)) {
                    tracker.destroy();
                }
            });
        } else if (event.getEntity() instanceof EnderDragon && !tracker.claimed()) {
            scheduler.runLater(Duration.ofMillis(50), () -> {
                if (active) {
                    start();
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        tracker.observePlayer(event.getPlayer());
        compass.updateInventory(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        if (tracker.holdsTrackedEgg(event.getPlayer())) {
            tracker.trackHolder(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        discoverChunk(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkUnload(ChunkUnloadEvent event) {
        discoverChunk(event.getChunk());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectEnderChestClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getType() != InventoryType.ENDER_CHEST) {
            return;
        }
        boolean top = event.getRawSlot() >= 0 && event.getRawSlot() < event.getView().getTopInventory().getSize();
        boolean incoming = top && DragonEggTracker.containsDragonEgg(event.getCursor());
        if (top && event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
            incoming |= DragonEggTracker
                    .containsDragonEgg(event.getWhoClicked().getInventory().getItem(event.getHotbarButton()));
        }
        if (top && event.getClick() == ClickType.SWAP_OFFHAND) {
            incoming |= DragonEggTracker.containsDragonEgg(event.getWhoClicked().getInventory().getItemInOffHand());
        }
        incoming |= !top && event.getClickedInventory() != null
                && event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                && DragonEggTracker.containsDragonEgg(event.getCurrentItem());
        if (incoming) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player) {
                compass.rejectEnderChest(player);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectEnderChestDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getType() == InventoryType.ENDER_CHEST
                && event.getNewItems().entrySet().stream().anyMatch(entry -> entry.getKey() >= 0
                        && entry.getKey() < event.getView().getTopInventory().getSize()
                        && DragonEggTracker.containsDragonEgg(entry.getValue()))) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player) {
                compass.rejectEnderChest(player);
            }
        }
    }

    private void later(Runnable action) {
        scheduler.runLater(Duration.ofMillis(50), () -> {
            if (active) {
                action.run();
            }
        });
    }

    private void scheduleRefresh() {
        if (refreshScheduled) {
            return;
        }
        refreshScheduled = true;
        scheduler.runLater(Duration.ofMillis(50), () -> {
            refreshScheduled = false;
            if (!active) {
                pendingInventories.clear();
                return;
            }
            if (!pendingInventories.isEmpty()) {
                var inventories = new ArrayList<>(pendingInventories);
                pendingInventories.clear();
                for (Inventory inventory : inventories) {
                    tracker.observeInventory(inventory);
                }
            }
            tracker.refresh();
        });
    }

    private void inventoriesChanged(Inventory source, Inventory destination) {
        if (source != null) {
            pendingInventories.add(source);
        }
        if (destination != null) {
            pendingInventories.add(destination);
        }
        scheduleRefresh();
    }

    private static boolean clickInvolvesEgg(InventoryClickEvent event) {
        if (DragonEggTracker.containsDragonEgg(event.getCursor())
                || DragonEggTracker.containsDragonEgg(event.getCurrentItem())) {
            return true;
        }
        ClickType click = event.getClick();
        if (click == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
            return DragonEggTracker
                    .containsDragonEgg(event.getWhoClicked().getInventory().getItem(event.getHotbarButton()));
        }
        if (click == ClickType.SWAP_OFFHAND) {
            return DragonEggTracker.containsDragonEgg(event.getWhoClicked().getInventory().getItemInOffHand());
        }
        return click == ClickType.UNKNOWN;
    }

    private static boolean dragInvolvesEgg(InventoryDragEvent event) {
        ItemStack oldCursor = event.getOldCursor();
        if (oldCursor != null && !oldCursor.getType().isAir()) {
            return DragonEggTracker.containsDragonEgg(oldCursor);
        }
        for (ItemStack item : event.getNewItems().values()) {
            if (DragonEggTracker.containsDragonEgg(item)) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (clickInvolvesEgg(event)) {
            inventoriesChanged(event.getView().getBottomInventory(), event.getView().getTopInventory());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (dragInvolvesEgg(event)) {
            inventoriesChanged(event.getView().getBottomInventory(), event.getView().getTopInventory());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!tracker.isDestroyed()) {
            tracker.observeInventory(event.getInventory());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (tracker.isDestroyed()) {
            return;
        }
        Custody kind = tracker.custody();
        if (tracker.claimed() && kind != Custody.UNKNOWN && kind != Custody.CONTAINER
                && kind != Custody.INVENTORY_ENTITY
                && !tracker.isTrackedPlayer(event.getPlayer())
                && !DragonEggTracker.containsDragonEgg(event.getPlayer().getItemOnCursor())) {
            return;
        }
        inventoriesChanged(event.getView().getBottomInventory(), event.getInventory());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectEnderChestMove(InventoryMoveItemEvent event) {
        if (event.getDestination().getType() == InventoryType.ENDER_CHEST
                && DragonEggTracker.containsDragonEgg(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        if (DragonEggTracker.containsDragonEgg(event.getItem())) {
            inventoriesChanged(event.getSource(), event.getDestination());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryPickup(InventoryPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (!DragonEggTracker.containsDragonEgg(stack)) {
            return;
        }
        if (tracker.containsTrackedEgg(stack)) {
            tracker.trackInventory(event.getInventory());
        }
        inventoriesChanged(event.getInventory(), null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectEnderChestPickup(InventoryPickupItemEvent event) {
        if (event.getInventory().getType() == InventoryType.ENDER_CHEST
                && DragonEggTracker.containsDragonEgg(event.getItem().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        event.getEntities().forEach(this::discoverEntity);
        tracker.entitiesLoaded(event.getChunk(), event.getEntities());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldLoad(WorldLoadEvent event) {
        for (Chunk chunk : event.getWorld().getLoadedChunks()) {
            discoverChunk(chunk);
        }
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        ItemStack result = event.getInventory().getResult();
        if (compass.isTrackingCompass(result) && compass.update(result)) {
            event.getInventory().setResult(result);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction().isRightClick() && compass.isTrackingCompass(event.getItem())) {
            compass.report(event.getPlayer(), event.getItem());
        }
    }
}
