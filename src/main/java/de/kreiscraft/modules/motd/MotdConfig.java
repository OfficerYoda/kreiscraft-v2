package de.kreiscraft.modules.motd;

import java.util.List;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/** MiniMessage MOTDs; each server-list ping shows one at random. An empty list keeps the vanilla MOTD. */
@ConfigSerializable
public record MotdConfig(List<String> messages) {

    public MotdConfig {
        messages = messages == null ? List.of() : List.copyOf(messages);
    }
}
