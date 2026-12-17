package de.kreiscraft;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.keys.PaintingVariantKeys;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;

/**
 * Registers the custom painting variants served by the resource pack.
 *
 * <p>The variants are deliberately not added to the {@code placeable} tag, so players cannot roll
 * them by placing ordinary paintings. They only appear on paintings given with the
 * {@code painting/variant} item component.
 */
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
    }
}
