package de.kreiscraft.core.message;

import de.kreiscraft.core.config.BundledDefaults;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

/**
 * MiniMessage-backed {@link MessageService} that loads every bundled language tree and renders each
 * recipient in the language they persisted.
 *
 * <p>Recipient preference takes precedence over the server language ({@code core.language}). An
 * unknown stored locale, or a locale with no matching tree, warns once and falls back to the server
 * language so malformed data never blanks a player's output. Broadcasts render once per distinct
 * effective recipient language; the console receives the server language.
 */
public final class ConfigurateMessageService implements MessageService {

    private static final Logger LOGGER =
            Logger.getLogger(ConfigurateMessageService.class.getName());
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final List<String> BUNDLED_LANGUAGES = List.of("de.yml", "en.yml");

    private final Path langFolder;
    private final ClassLoader jarLoader;
    private final String defaultLanguage;
    private final Server server;
    private final RecipientLocaleResolver localeResolver;
    private final Set<String> warnedKeys = ConcurrentHashMap.newKeySet();
    private final Set<String> warnedLocales = ConcurrentHashMap.newKeySet();
    private volatile Map<String, LangTree> trees = Map.of();

    public ConfigurateMessageService(
            Path dataFolder, ClassLoader jarLoader, String defaultLanguage, Server server)
            throws IOException {
        this(dataFolder, jarLoader, defaultLanguage, server, RecipientLocaleResolver.EMPTY);
    }

    public ConfigurateMessageService(
            Path dataFolder,
            ClassLoader jarLoader,
            String defaultLanguage,
            Server server,
            RecipientLocaleResolver localeResolver)
            throws IOException {
        this.langFolder = dataFolder.resolve("lang");
        this.jarLoader = jarLoader;
        this.defaultLanguage = defaultLanguage;
        this.server = server;
        this.localeResolver = localeResolver;
        Files.createDirectories(langFolder);
        for (String name : BUNDLED_LANGUAGES) {
            copyIfMissing(name);
        }
        reload();
    }

    private void copyIfMissing(String name) throws IOException {
        Path target = langFolder.resolve(name);
        if (Files.exists(target)) {
            return;
        }
        try (InputStream in = jarLoader.getResourceAsStream("lang/" + name)) {
            if (in == null) {
                throw new IOException("missing JAR resource lang/" + name);
            }
            Files.copy(in, target);
        }
    }

    @Override
    public void reload() throws IOException {
        for (String name : BUNDLED_LANGUAGES) {
            List<String> added =
                    BundledDefaults.addMissing(langFolder.resolve(name), jarLoader, "lang/" + name);
            if (!added.isEmpty()) {
                LOGGER.log(
                        Level.INFO,
                        "added {0} missing keys to lang/{1}: {2}",
                        new Object[] {added.size(), name, String.join(", ", added)});
            }
        }
        Map<String, LangTree> loaded = new LinkedHashMap<>();
        for (Path file : listLanguageFiles()) {
            String name = file.getFileName().toString();
            String code = name.substring(0, name.length() - ".yml".length()).toLowerCase(Locale.ROOT);
            ConfigurationNode root = YamlConfigurationLoader.builder().path(file).build().load();
            Map<String, String> flat = new HashMap<>();
            flatten(root, "", flat);
            loaded.put(code, new LangTree(Map.copyOf(flat)));
        }
        Map<String, LangTree> snapshot = Collections.unmodifiableMap(loaded);
        this.trees = snapshot;
        if (treeForLocale(snapshot, defaultLanguage) == null && !snapshot.isEmpty()) {
            LOGGER.log(
                    Level.WARNING,
                    "no language file for server language ''{0}''; available: {1}",
                    new Object[] {defaultLanguage, snapshot.keySet()});
        }
    }

    private static void flatten(ConfigurationNode node, String prefix, Map<String, String> out) {
        if (node.isMap()) {
            for (Map.Entry<Object, ? extends ConfigurationNode> entry : node.childrenMap().entrySet()) {
                String childKey =
                        prefix.isEmpty() ? entry.getKey().toString() : prefix + "." + entry.getKey();
                flatten(entry.getValue(), childKey, out);
            }
        } else if (!prefix.isEmpty()) {
            String value = node.getString();
            if (value != null) {
                out.put(prefix, value);
            }
        }
    }

    private List<Path> listLanguageFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        try (var stream = Files.list(langFolder)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".yml"))
                    .sorted()
                    .forEach(files::add);
        }
        return files;
    }

    private static LangTree treeForLocale(Map<String, LangTree> snapshot, String code) {
        if (code == null) {
            return null;
        }
        return snapshot.get(code.toLowerCase(Locale.ROOT));
    }

    /** The server-language tree, used whenever no recipient preference applies. */
    private LangTree serverTree(Map<String, LangTree> snapshot) {
        LangTree tree = treeForLocale(snapshot, defaultLanguage);
        if (tree == null && !snapshot.isEmpty()) {
            tree = snapshot.values().iterator().next();
        }
        return tree;
    }

    @Override
    public Component render(String key, Object... placeholders) {
        return renderFrom(serverTree(this.trees), key, placeholders);
    }

    @Override
    public Locale localeFor(CommandSender recipient) {
        Map<String, LangTree> snapshot = this.trees;
        String code = localeResolver.localeCodeFor(recipient).orElse(null);
        String effective =
                (code != null && treeForLocale(snapshot, code) != null) ? code : defaultLanguage;
        return localeOf(effective);
    }

    private static Locale localeOf(String code) {
        if (code == null) {
            return Locale.ENGLISH;
        }
        return switch (code.toLowerCase(Locale.ROOT)) {
            case "de" -> Locale.GERMAN;
            default -> Locale.ENGLISH;
        };
    }

    @Override
    public Component renderFor(CommandSender recipient, String key, Object... placeholders) {
        return renderFrom(resolveTreeFor(this.trees, recipient), key, placeholders);
    }

    private LangTree resolveTreeFor(Map<String, LangTree> snapshot, CommandSender recipient) {
        String code = localeResolver.localeCodeFor(recipient).orElse(null);
        LangTree tree = treeForLocale(snapshot, code);
        if (code != null && tree == null) {
            if (warnedLocales.add(code)) {
                LOGGER.log(
                        Level.WARNING,
                        "stored language ''{0}'' has no language file; falling back to ''{1}''",
                        new Object[] {code, defaultLanguage});
            }
        }
        return tree != null ? tree : serverTree(snapshot);
    }

    private Component renderFrom(LangTree tree, String key, Object... placeholders) {
        if (tree == null) {
            return MM.deserialize("<red>[?" + key + "]</red>");
        }
        if (placeholders.length == 0) {
            Component cached = tree.staticCache.get(key);
            if (cached != null) {
                return cached;
            }
        }
        String raw = tree.messages.get(key);
        if (raw == null) {
            if (warnedKeys.add(key)) {
                LOGGER.log(Level.WARNING, "missing message key: {0}", key);
            }
            return MM.deserialize("<red>[?" + key + "]</red>");
        }
        if (placeholders.length == 0) {
            return tree.staticCache.computeIfAbsent(key, k -> MM.deserialize(raw, tree.prefixResolver));
        }
        TagResolver[] resolvers = buildResolvers(tree, placeholders);
        return MM.deserialize(raw, resolvers);
    }

    private static TagResolver[] buildResolvers(LangTree tree, Object[] placeholders) {
        if (placeholders.length % 2 != 0) {
            throw new IllegalArgumentException("placeholders must be name/value pairs");
        }
        TagResolver[] out = new TagResolver[(placeholders.length / 2) + 1];
        // add global <prefix>
        out[0] = tree.prefixResolver;
        for (int i = 0; i < placeholders.length; i += 2) {
            String name = (String) placeholders[i];
            Object value = placeholders[i + 1];
            // Component placeholders keep their own styling and recipient-language rendering;
            // numbers cannot contain MiniMessage tags; everything else is MiniMessage-aware text.
            if (value instanceof Component component) {
                out[1 + (i / 2)] = Placeholder.component(name, component);
            } else if (value instanceof Number) {
                out[1 + (i / 2)] = Placeholder.unparsed(name, String.valueOf(value));
            } else {
                out[1 + (i / 2)] = Placeholder.parsed(name, String.valueOf(value));
            }
        }
        return out;
    }

    @Override
    public void send(CommandSender sender, String key, Object... placeholders) {
        sender.sendMessage(renderFor(sender, key, placeholders));
    }

    @Override
    public void broadcast(String key, Object... placeholders) {
        Map<String, LangTree> snapshot = this.trees;
        Map<LangTree, Component> rendered = new IdentityHashMap<>();
        for (Player player : server.getOnlinePlayers()) {
            LangTree tree = resolveTreeFor(snapshot, player);
            Component message = rendered.get(tree);
            if (message == null) {
                message = renderFrom(tree, key, placeholders);
                rendered.put(tree, message);
            }
            player.sendMessage(message);
        }
        CommandSender console = server.getConsoleSender();
        if (console != null) {
            LangTree serverTree = serverTree(snapshot);
            Component message = rendered.get(serverTree);
            if (message == null) {
                message = renderFrom(serverTree, key, placeholders);
            }
            console.sendMessage(message);
        }
    }

    private static final class LangTree {
        private final Map<String, String> messages;
        private final TagResolver prefixResolver;
        private final ConcurrentHashMap<String, Component> staticCache = new ConcurrentHashMap<>();

        private LangTree(Map<String, String> messages) {
            this.messages = messages;
            this.prefixResolver = Placeholder.parsed("prefix", messages.getOrDefault("prefix", ""));
        }
    }
}
