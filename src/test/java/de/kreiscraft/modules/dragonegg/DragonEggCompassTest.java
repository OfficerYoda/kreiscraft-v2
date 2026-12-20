package de.kreiscraft.modules.dragonegg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.kreiscraft.core.message.MessageService;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

class DragonEggCompassTest {
    @TempDir
    Path folder;
    private ServerMock server;
    private DragonEggTracker tracker;
    private DragonEggCompass compass;
    private MessageService messages;
    private final AtomicLong now = new AtomicLong(1_000_000);

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        var data = new DragonEggData(folder);
        data.load();
        tracker = new DragonEggTracker(server, data, now::get);
        messages = mock(MessageService.class);
        org.mockito.Mockito.when(messages.renderFor(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(Object[].class)))
                .thenReturn(net.kyori.adventure.text.Component.empty());
        compass = new DragonEggCompass(server, tracker, messages, now::get);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void recipeUsesExactlyCompassAndDragonHeadAndDoesNotChangeOrdinaryCompasses() {
        assertThat(compass.recipe().getIngredientList()).extracting(ItemStack::getType)
                .containsExactlyInAnyOrder(Material.COMPASS, Material.DRAGON_HEAD);
        assertThat(compass.isTrackingCompass(compass.recipe().getResult())).isTrue();
        ItemStack ordinary = new ItemStack(Material.COMPASS);
        var before = ordinary.clone();
        compass.update(ordinary);
        assertThat(ordinary).isEqualTo(before);
    }

    @Test
    void trackingCompassesGlowAndUnavailableTargetsUseAnOutOfBoundsLodestone() {
        ItemStack tracking = compass.recipe().getResult();
        CompassMeta meta = (CompassMeta) tracking.getItemMeta();
        assertThat(meta.hasEnchantmentGlintOverride()).isTrue();
        assertThat(meta.getEnchantmentGlintOverride()).isTrue();
        assertThat(meta.getLodestone()).isNotNull();
        assertThat(meta.getLodestone().getBlockY()).isLessThan(meta.getLodestone().getWorld().getMinHeight());
        assertThat(meta.isLodestoneTracked()).isFalse();
        var block = server.getWorld("world").getBlockAt(3, 70, 4);
        block.setType(Material.DRAGON_EGG);
        tracker.claimBlock(block);
        tracker.sample();
        compass.update(tracking);
        assertThat(((CompassMeta) tracking.getItemMeta()).getLodestone()).isEqualTo(block.getLocation());
        tracker.destroy();
        tracking.editMeta(itemMeta -> itemMeta.setEnchantmentGlintOverride(null));
        compass.update(tracking);
        meta = (CompassMeta) tracking.getItemMeta();
        assertThat(meta.getEnchantmentGlintOverride()).isTrue();
        assertThat(meta.getLodestone().getBlockY()).isLessThan(meta.getLodestone().getWorld().getMinHeight());
    }

    @Test
    void countdownUsesConfiguredIntervalRoundsUpAndNeverBecomesNegative() throws Exception {
        var interval = new java.util.concurrent.atomic.AtomicReference<>(java.time.Duration.ofSeconds(20));
        var data = new DragonEggData(folder);
        data.load();
        tracker = new DragonEggTracker(server, data, now::get, interval::get);
        compass = new DragonEggCompass(server, tracker, messages, now::get);
        var player = server.addPlayer();
        player.teleport(new Location(server.getWorld("world"), 0, 70, 0));
        var block = player.getWorld().getBlockAt(3, 70, 4);
        block.setType(Material.DRAGON_EGG);
        tracker.claimBlock(block);
        tracker.sample();
        var tracking = compass.recipe().getResult();
        now.addAndGet(7_500);
        compass.report(player, tracking);
        verify(messages).renderFor(player, "dragon-egg.ping", "distance", 5L, "seconds", 13L);
        interval.set(java.time.Duration.ofSeconds(10));
        compass.report(player, tracking);
        verify(messages).renderFor(player, "dragon-egg.ping", "distance", 5L, "seconds", 3L);
        now.addAndGet(10_000);
        compass.report(player, tracking);
        verify(messages).renderFor(player, "dragon-egg.ping", "distance", 5L, "seconds", 0L);
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    void rightClickReportsDistanceAndNextPingCountdownInTheActionBar() {
        var player = server.addPlayer();
        player.teleport(new Location(server.getWorld("world"), 0, 70, 0));
        var block = player.getWorld().getBlockAt(3, 70, 4);
        block.setType(Material.DRAGON_EGG);
        tracker.claimBlock(block);
        tracker.sample();
        now.addAndGet(30_000);
        ItemStack tracking = compass.recipe().getResult();
        var distanceMessage = net.kyori.adventure.text.Component.text("5 blocks away, 30 seconds till next ping");
        org.mockito.Mockito.when(messages.renderFor(player, "dragon-egg.ping", "distance", 5L, "seconds", 30L))
                .thenReturn(distanceMessage);
        compass.report(player, tracking);
        verify(messages).renderFor(player, "dragon-egg.ping", "distance", 5L, "seconds", 30L);
        assertThat(player.nextActionBar()).isEqualTo(distanceMessage);
        assertThat(player.nextMessage()).isNull();
        assertThat(((CompassMeta) tracking.getItemMeta()).getLodestone()).isEqualTo(block.getLocation());
        player.teleport(new Location(server.addSimpleWorld("other"), 0, 70, 0));
        var dimensionMessage =
                net.kyori.adventure.text.Component.text("minecraft:overworld, 30 seconds till next ping");
        org.mockito.Mockito.when(messages.renderFor(player, "dragon-egg.dimension", "dimension",
                block.getWorld().getKey().toString(), "seconds", 30L)).thenReturn(dimensionMessage);
        compass.report(player, tracking);
        verify(messages).renderFor(player, "dragon-egg.dimension", "dimension", block.getWorld().getKey().toString(),
                "seconds", 30L);
        assertThat(player.nextActionBar()).isEqualTo(dimensionMessage);
        tracker.destroy();
        var unavailable = net.kyori.adventure.text.Component.text("The dragon egg location is unavailable.");
        org.mockito.Mockito.when(messages.renderFor(player, "dragon-egg.unavailable")).thenReturn(unavailable);
        compass.report(player, tracking);
        verify(messages).renderFor(player, "dragon-egg.unavailable");
        assertThat(player.nextActionBar()).isEqualTo(unavailable);
        assertThat(player.nextMessage()).isNull();
    }

    @Test
    void unchangedCompassSkipsInventorySlotRewriteUntilTargetChanges() {
        var player = server.addPlayer();
        ItemStack tracking = compass.recipe().getResult();
        assertThat(compass.update(tracking)).isFalse();
        player.getInventory().setItem(0, tracking);
        var spiedInventory = org.mockito.Mockito.spy(player.getInventory());
        var spiedPlayer = org.mockito.Mockito.spy(player);
        org.mockito.Mockito.doReturn(spiedInventory).when(spiedPlayer).getInventory();

        compass.updateInventory(spiedPlayer);
        org.mockito.Mockito.verify(spiedInventory, org.mockito.Mockito.never())
                .setItem(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.any());

        var block = server.getWorld("world").getBlockAt(30, 70, 40);
        block.setType(Material.DRAGON_EGG);
        tracker.claimBlock(block);
        tracker.sample();
        compass.updateInventory(spiedPlayer);
        org.mockito.Mockito.verify(spiedInventory, org.mockito.Mockito.times(1))
                .setItem(org.mockito.ArgumentMatchers.eq(0), org.mockito.ArgumentMatchers.any());
        assertThat(((CompassMeta) player.getInventory().getItem(0).getItemMeta()).getLodestone())
                .isEqualTo(block.getLocation());

        compass.updateInventory(spiedPlayer);
        org.mockito.Mockito.verify(spiedInventory, org.mockito.Mockito.times(1))
                .setItem(org.mockito.ArgumentMatchers.eq(0), org.mockito.ArgumentMatchers.any());
    }
}
