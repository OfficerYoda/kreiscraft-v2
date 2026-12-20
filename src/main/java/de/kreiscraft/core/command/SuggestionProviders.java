package de.kreiscraft.core.command;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.MessageComponentSerializer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Server;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

/**
 * Shared Brigadier completion providers used by Kreiscraft command trees.
 *
 * <p>Commands should consume these instead of re-implementing profile or registry scans, so that
 * every command offers the same candidate names and the same authorization. Each factory returns a
 * {@link SuggestionProvider} that:
 *
 * <ul>
 *   <li>emits nothing when the sender lacks the supplied permission — mirroring the command's own
 *       {@code .requires(...)} authorization so suggestions never leak to unauthorized senders;
 *   <li>restricts offline candidates to <em>known</em> profiles ({@link
 *       OfflinePlayer#hasPlayedBefore()}), matching the visibility rule used when a command opens a
 *       historical player's data;
 *   <li>filters candidates against the partially typed input (case-insensitively) and returns them
 *       in a deterministic order.
 * </ul>
 */
public final class SuggestionProviders {

    private static final List<String> SPAWNABLE_ENTITY_TYPES =
            Arrays.stream(EntityType.values())
                    .filter(EntityType::isSpawnable)
                    .map(type -> type.name().toLowerCase(Locale.ROOT))
                    .sorted()
                    .toList();

    private static final List<String> PARTICLE_NAMES =
            Arrays.stream(Particle.values())
                    .map(particle -> particle.name().toLowerCase(Locale.ROOT))
                    .sorted()
                    .toList();

    // ponytail: caches confirmed hasPlayedBefore() UUIDs per Server (true never reverts to false)
    // so repeated tab-completions skip .dat disk checks; swap for a join-event cache if
    // getOfflinePlayers() directory listing itself becomes a bottleneck.
    private static final Map<Server, Set<UUID>> CONFIRMED_OFFLINE_UUIDS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private SuggestionProviders() {}

    /** Suggests the names of every currently-online player. */
    public static SuggestionProvider<CommandSourceStack> onlinePlayers(
            Server server, String permission) {
        return gated(
                permission,
                (ctx, builder) -> {
                    String remaining = builder.getRemainingLowerCase();
                    Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    for (Player online : server.getOnlinePlayers()) {
                        String name = online.getName();
                        if (name != null && matchesPrefix(name, remaining)) {
                            names.add(name);
                        }
                    }
                    for (String name : names) {
                        builder.suggest(name);
                    }
                    return builder.buildFuture();
                });
    }

    /**
     * Suggests every currently-online player plus every known-offline profile (a profile that has
     * played before and still has a resolved name).
     */
    public static SuggestionProvider<CommandSourceStack> onlineAndKnownOfflineProfiles(
            Server server, String permission) {
        Set<UUID> confirmed =
                CONFIRMED_OFFLINE_UUIDS.computeIfAbsent(
                        server, ignored -> ConcurrentHashMap.newKeySet());
        return gated(
                permission,
                (ctx, builder) -> {
                    String remaining = builder.getRemainingLowerCase();
                    Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    for (Player online : server.getOnlinePlayers()) {
                        String name = online.getName();
                        if (name != null && matchesPrefix(name, remaining)) {
                            names.add(name);
                        }
                    }
                    for (OfflinePlayer offline : server.getOfflinePlayers()) {
                        if (offline == null) {
                            continue;
                        }
                        String name = offline.getName();
                        if (name == null
                                || !matchesPrefix(name, remaining)
                                || names.contains(name)) {
                            continue;
                        }
                        if (hasPlayedBefore(offline, confirmed)) {
                            names.add(name);
                        }
                    }
                    for (String name : names) {
                        builder.suggest(name);
                    }
                    return builder.buildFuture();
                });
    }

    /**
     * Suggests the literal {@code all} alongside the names of every currently-online player, so
     * commands such as {@code /sudo} can offer their broadcast target alongside concrete players.
     */
    public static SuggestionProvider<CommandSourceStack> allAndOnlinePlayers(
            Server server, String permission) {
        return gated(
                permission,
                (ctx, builder) -> {
                    String remaining = builder.getRemainingLowerCase();
                    if (matchesPrefix("all", remaining)) {
                        builder.suggest("all");
                    }
                    Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                    for (Player online : server.getOnlinePlayers()) {
                        String name = online.getName();
                        if (name != null && matchesPrefix(name, remaining)) {
                            names.add(name);
                        }
                    }
                    for (String name : names) {
                        builder.suggest(name);
                    }
                    return builder.buildFuture();
                });
    }

    /** Suggests every spawnable {@link EntityType} by its lowercase name. */
    public static SuggestionProvider<CommandSourceStack> entityTypes(String permission) {
        return gated(
                permission,
                (ctx, builder) -> {
                    String remaining = builder.getRemainingLowerCase();
                    for (String name : SPAWNABLE_ENTITY_TYPES) {
                        if (name.startsWith(remaining)) {
                            builder.suggest(name);
                        }
                    }
                    return builder.buildFuture();
                });
    }

    /** Suggests every {@link Particle} by its lowercase name. */
    public static SuggestionProvider<CommandSourceStack> particles(String permission) {
        return particles(permission, source -> null, source -> null);
    }

    /**
     * Suggests every {@link Particle} by its lowercase name, marking the player's effective
     * preference with a tooltip so the completion reflects the particle the command would actually
     * use. The effective particle is still suggested even when it is no longer a distinct entry
     * (for example a particle the player selected before the enum changed).
     *
     * @param effectivePreference resolves the sender's effective particle, or {@code null} when none
     *     applies (the provider then behaves like {@link #particles(String)})
     * @param preferenceTooltip renders the marker shown on the effective particle's suggestion, or
     *     {@code null} for no tooltip
     */
    public static SuggestionProvider<CommandSourceStack> particles(
            String permission,
            Function<CommandSourceStack, Particle> effectivePreference,
            Function<CommandSourceStack, Component> preferenceTooltip) {
        return gated(
                permission,
                (ctx, builder) -> {
                    CommandSourceStack source = ctx.getSource();
                    Particle preferred = effectivePreference.apply(source);
                    String preferredName =
                            preferred == null ? null : preferred.name().toLowerCase(Locale.ROOT);
                    Component tooltip =
                            preferred == null ? null : preferenceTooltip.apply(source);

                    String remaining = builder.getRemainingLowerCase();
                    for (String name : PARTICLE_NAMES) {
                        if (!name.equals(preferredName) && name.startsWith(remaining)) {
                            builder.suggest(name);
                        }
                    }

                    if (preferredName != null && preferredName.startsWith(remaining)) {
                        if (tooltip != null) {
                            builder.suggest(
                                    preferredName,
                                    MessageComponentSerializer.message().serialize(tooltip));
                        } else {
                            builder.suggest(preferredName);
                        }
                    }
                    return builder.buildFuture();
                });
    }

    private static SuggestionProvider<CommandSourceStack> gated(
            String permission, SuggestionProvider<CommandSourceStack> delegate) {
        return (ctx, builder) -> {
            if (!ctx.getSource().getSender().hasPermission(permission)) {
                return builder.buildFuture();
            }
            return delegate.getSuggestions(ctx, builder);
        };
    }

    private static boolean hasPlayedBefore(OfflinePlayer offline, Set<UUID> confirmed) {
        UUID id = offline.getUniqueId();
        if (id != null && confirmed.contains(id)) {
            return true;
        }
        if (!offline.hasPlayedBefore()) {
            return false;
        }
        if (id != null) {
            confirmed.add(id);
        }
        return true;
    }

    private static boolean matchesPrefix(String value, String remainingLowerCase) {
        return value.regionMatches(true, 0, remainingLowerCase, 0, remainingLowerCase.length());
    }
}
