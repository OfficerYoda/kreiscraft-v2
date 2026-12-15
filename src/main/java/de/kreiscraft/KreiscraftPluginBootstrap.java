package de.kreiscraft;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.keys.PaintingVariantKeys;
import io.papermc.paper.registry.keys.tags.PaintingVariantTagKeys;
import io.papermc.paper.tag.TagEntry;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Art;

/** Registers the custom painting variants served by the resource pack. */
public final class KreiscraftPluginBootstrap implements PluginBootstrap {

    /** Matches {@code assets/kreiscraft/textures/painting/banner.png} in the resource pack. */
    public static final Key BANNER = Key.key("kreiscraft", "banner");

    @Override
    public void bootstrap(BootstrapContext context) {
        var lifecycle = context.getLifecycleManager();

        lifecycle.registerEventHandler(RegistryEvents.PAINTING_VARIANT.compose(), event ->
                event.registry().register(PaintingVariantKeys.create(BANNER), painting -> painting
                        .assetId(BANNER)
                        .width(4)
                        .height(3)
                        .title(Component.text("Kreiscraft Title Banner"))
                        .author(Component.text("kreiscraft"))));

        lifecycle.registerEventHandler(
                LifecycleEvents.TAGS.preFlatten(RegistryKey.PAINTING_VARIANT), event ->
                        event.registrar().addToTag(PaintingVariantTagKeys.PLACEABLE,
                                List.of(TagEntry.<Art>valueEntry(
                                        PaintingVariantKeys.create(BANNER)))));
    }
}
