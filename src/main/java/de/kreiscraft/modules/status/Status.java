package de.kreiscraft.modules.status;

import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public record Status(String prefix, String suffix, int color) {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN_TEXT = PlainTextComponentSerializer.plainText();
    private static final Status DEFAULTS = new Status("<gray>Player ", "", 0xAAAAAA);
    // ponytail: bounded map cleared at cap; replace with LRU cache if unique statuses exceed hundreds
    private static final int MAX_CACHE_SIZE = 512;
    private static final ConcurrentHashMap<Status, Rendered> RENDERED_CACHE = new ConcurrentHashMap<>();

    private record Rendered(
            String spacedPrefix,
            String spacedSuffix,
            Component prefixComponent,
            Component suffixComponent,
            NamedTextColor namedColor) {
    }

    /** Default status applied when no player-specific entry exists. */
    public static Status defaults() {
        return DEFAULTS;
    }

    public Component prefixComponent() {
        return rendered().prefixComponent();
    }

    public Component suffixComponent() {
        return rendered().suffixComponent();
    }

    public String spacedPrefix() {
        return rendered().spacedPrefix();
    }

    public String spacedSuffix() {
        return rendered().spacedSuffix();
    }

    NamedTextColor namedColor() {
        return rendered().namedColor();
    }

    public Component displayName(String name) {
        Rendered r = rendered();
        return MINI_MESSAGE.deserialize(r.spacedPrefix() + MINI_MESSAGE.escapeTags(name) + r.spacedSuffix());
    }

    private Rendered rendered() {
        Rendered cached = RENDERED_CACHE.get(this);
        if (cached != null) {
            return cached;
        }
        Rendered computed = computeRendered();
        if (RENDERED_CACHE.size() >= MAX_CACHE_SIZE) {
            RENDERED_CACHE.clear();
        }
        RENDERED_CACHE.put(this, computed);
        return computed;
    }

    private Rendered computeRendered() {
        Component rawPrefix = MINI_MESSAGE.deserialize(prefix);
        String prefixText = PLAIN_TEXT.serialize(rawPrefix);
        String spacedPrefix;
        Component prefixComponent;
        if (prefixText.isEmpty() || prefixText.endsWith(" ")) {
            spacedPrefix = prefix;
            prefixComponent = rawPrefix;
        } else {
            spacedPrefix = prefix + " ";
            prefixComponent = MINI_MESSAGE.deserialize(spacedPrefix);
        }

        Component rawSuffix = MINI_MESSAGE.deserialize(suffix);
        String suffixText = PLAIN_TEXT.serialize(rawSuffix);
        String spacedSuffix;
        Component suffixComponent;
        if (suffixText.isEmpty() || suffixText.startsWith(" ")) {
            spacedSuffix = suffix;
            suffixComponent = rawSuffix;
        } else {
            spacedSuffix = " " + suffix;
            suffixComponent = MINI_MESSAGE.deserialize(spacedSuffix);
        }

        NamedTextColor namedColor = NamedTextColor.nearestTo(TextColor.color(color & 0x00FFFFFF));
        return new Rendered(spacedPrefix, spacedSuffix, prefixComponent, suffixComponent, namedColor);
    }
}
