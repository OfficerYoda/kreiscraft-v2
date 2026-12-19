package de.kreiscraft.shared.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.block.ShulkerBox;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class ItemContentsTest {

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void plainItemsAndNonContainerBlocks_behaveIdentically() {
        assertThat(ItemContents.containsDragonEgg(null)).isFalse();
        assertThat(ItemContents.containsDragonEgg(new ItemStack(Material.AIR))).isFalse();
        assertThat(ItemContents.containsDragonEgg(new ItemStack(Material.DRAGON_EGG))).isTrue();
        assertThat(ItemContents.containsDragonEgg(new ItemStack(Material.DIAMOND_SWORD))).isFalse();

        ItemStack namedSword = new ItemStack(Material.DIAMOND_SWORD);
        namedSword.editMeta(meta -> meta.displayName(Component.text("Excalibur")));
        assertThat(ItemContents.containsDragonEgg(namedSword)).isFalse();

        assertThat(ItemContents.containsDragonEgg(new ItemStack(Material.STONE))).isFalse();
        ItemStack namedStone = new ItemStack(Material.STONE);
        namedStone.editMeta(meta -> meta.displayName(Component.text("Pet Rock")));
        assertThat(ItemContents.containsDragonEgg(namedStone)).isFalse();

        assertThat(ItemContents.containsDragonEgg(new ItemStack(Material.SHULKER_BOX))).isFalse();
    }

    @Test
    void shulkerBox_findsAndEditsNestedDragonEgg() {
        ItemStack shulker = new ItemStack(Material.SHULKER_BOX);
        BlockStateMeta meta = (BlockStateMeta) shulker.getItemMeta();
        ShulkerBox box = (ShulkerBox) meta.getBlockState();
        box.getInventory().setItem(4, new ItemStack(Material.DRAGON_EGG));
        meta.setBlockState(box);
        shulker.setItemMeta(meta);

        assertThat(ItemContents.containsDragonEgg(shulker)).isTrue();

        boolean edited = ItemContents.editFirst(shulker, item -> {
            if (item.getType() == Material.DRAGON_EGG) {
                item.setAmount(0);
                return true;
            }
            return false;
        });

        assertThat(edited).isTrue();
        assertThat(ItemContents.containsDragonEgg(shulker)).isFalse();
    }

    @Test
    void bundles_findAndEditNestedDragonEgg() {
        for (Material bundleType : List.of(Material.BUNDLE, Material.RED_BUNDLE)) {
            ItemStack bundle = new ItemStack(bundleType);
            BundleMeta meta = (BundleMeta) bundle.getItemMeta();
            meta.setItems(List.of(new ItemStack(Material.STONE), new ItemStack(Material.DRAGON_EGG)));
            bundle.setItemMeta(meta);

            assertThat(ItemContents.containsDragonEgg(bundle)).isTrue();

            boolean edited = ItemContents.editFirst(bundle, item -> {
                if (item.getType() == Material.DRAGON_EGG) {
                    item.setAmount(0);
                    return true;
                }
                return false;
            });

            assertThat(edited).isTrue();
            assertThat(ItemContents.containsDragonEgg(bundle)).isFalse();
        }
    }
}
