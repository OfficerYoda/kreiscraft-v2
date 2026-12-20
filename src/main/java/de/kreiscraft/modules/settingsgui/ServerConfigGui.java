package de.kreiscraft.modules.settingsgui;

import de.kreiscraft.core.config.ConfigEditResult;
import de.kreiscraft.core.config.ConfigField;
import de.kreiscraft.core.config.ServerConfigSchema;
import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.shared.preferences.PlayerLanguage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import xyz.xenondevs.invui.Click;
import xyz.xenondevs.invui.gui.Gui;
import xyz.xenondevs.invui.item.AbstractItem;
import xyz.xenondevs.invui.item.ItemProvider;
import xyz.xenondevs.invui.item.ItemWrapper;

/**
 * Builds the InvUI {@link Gui} pages for the authorized Server Configuration editor.
 *
 * <p>The GUI enumerates the GUI-exposed fields declared by the {@link ServerConfigSchema} and groups
 * them by category: one page lists the categories, and each category page lists that category's
 * fields. Every edit is applied through {@link ServerConfigService}, so a value is validated and
 * durably persisted the moment it is clicked; rejected and failed edits change nothing and are
 * reported to the operator.
 *
 * <p>Layout is fixed so tests (and operators) can rely on stable slots:
 *
 * <pre>
 * Root page (6 rows)              Category page (6 rows)
 * slot  0..  Category entries     slot  0..  Field entries
 * slot 53   Back to Settings      slot 53   Back to categories
 * </pre>
 */
public final class ServerConfigGui {

    /** Slot that returns one level up. */
    static final int SLOT_BACK = 53;

    /** Module enablement is always the far-left slot of the bottom row. */
    static final int SLOT_MODULE_ENABLED = 45;

    /** First slot used for a category or field entry. */
    static final int FIRST_ENTRY_SLOT = 0;

    private static final Pattern WORD_SPLIT = Pattern.compile("[-_]");
    private static final List<Object> CORE_LANGUAGE_PATH = List.of("core", "language");

    /** Navigation callback used by the Server Configuration pages. */
    public interface Navigator {

        /** Opens a Server Configuration page for the player. */
        void openServerConfig(Player player, ServerConfigPage page);

        /** Leaves Server Configuration and reopens the Player Settings root. */
        void openSettingsRoot(Player player);

        /** Opens the anvil editor for a free-form string field. */
        void openStringEditor(Player player, ConfigField field, ServerConfigPage page);

        /** Opens the anvil editor for a list-valued field. */
        void openListEditor(Player player, ConfigField field, ServerConfigPage page);

        /** Opens the shared searchable particle picker. */
        default void pickParticle(
                Player player, Consumer<Particle> selection, Runnable cancellation) {
            ParticlePicker.open(player, selection, cancellation);
        }
    }

    private ServerConfigGui() {}

    /** The slot used for the {@code index}-th entry on a page. */
    static int entrySlot(int index) {
        return FIRST_ENTRY_SLOT + index;
    }

    /** The category keys declared by the schema, in stable order. */
    static List<String> categories(ServerConfigSchema schema) {
        return schema.fields().stream()
                .filter(ConfigField::guiExposed)
                .map(ServerConfigGui::categoryOf)
                .distinct()
                .sorted()
                .toList();
    }

    /** The category a field belongs to. Module enablement stays with its owning module. */
    static String categoryOf(ConfigField field) {
        return field.category();
    }

    /** The GUI-exposed fields in one category, in stable order. */
    static List<ConfigField> fieldsIn(ServerConfigSchema schema, String category) {
        return schema.fields().stream()
                .filter(field -> field.guiExposed() && categoryOf(field).equals(category))
                .toList();
    }

    /**
     * The module-enable field declared for {@code category}, or empty when the category has no enable
     * flag (such as {@code core}, which is not a module).
     */
    static Optional<ConfigField> moduleToggle(ServerConfigSchema schema, String category) {
        return schema.find(List.of("modules", category, "enabled"));
    }

    /** Whether the module backing {@code category} is currently enabled. */
    static boolean categoryEnabled(ServerConfigService editor, String category) {
        return moduleToggle(editor.schema(), category)
                .map(editor::current)
                .map(Boolean.TRUE::equals)
                .orElse(true);
    }

    /** Stable slot for a field, with each related group occupying one row. */
    static int fieldSlot(ServerConfigSchema schema, String category, ConfigField field) {
        if (isModuleEnabled(field)) {
            return SLOT_MODULE_ENABLED;
        }
        int row = 0;
        for (List<ConfigField> group : fieldGroups(fieldsIn(schema, category)).values()) {
            int column = group.indexOf(field);
            if (column >= 0) {
                return groupSlot(row, column);
            }
            row++;
        }
        throw new IllegalArgumentException("Field is not in category " + category);
    }

    private static int groupSlot(int row, int column) {
        int slot = row * 9 + column;
        // Larger categories use InvUI pagination in buildCategory.
        return slot >= SLOT_MODULE_ENABLED ? slot + 1 : slot;
    }

    /** Builds the category-list page. */
    public static Gui buildRoot(
            ServerConfigService editor,
            MessageService messages,
            Player player,
            Navigator navigator) {
        Gui gui = Gui.empty(9, 6);
        Map<String, Integer> fieldCounts = new TreeMap<>();
        Map<String, ConfigField> toggles = new HashMap<>();
        for (ConfigField field : editor.schema().fields()) {
            if (field.guiExposed()) {
                fieldCounts.merge(categoryOf(field), 1, Integer::sum);
            }
            if (isModuleEnabled(field)) {
                toggles.putIfAbsent(categoryOf(field), field);
            }
        }
        int index = 0;
        for (Map.Entry<String, Integer> entry : fieldCounts.entrySet()) {
            String category = entry.getKey();
            ConfigField toggle = toggles.get(category);
            int count = entry.getValue() - (toggle != null ? 1 : 0);
            gui.setItem(
                    entrySlot(index++),
                    categoryItem(editor, messages, navigator, category, count, toggle));
        }
        gui.setItem(SLOT_BACK, backItem(messages, navigator, false));
        return gui;
    }

    /** Builds one category's field-editor page. */
    public static Gui buildCategory(
            ServerConfigService editor,
            MessageService messages,
            Player player,
            Navigator navigator,
            ServerConfigSession session,
            String category) {
        List<ConfigField> fields = fieldsIn(editor.schema(), category);
        if (fields.size() > 52) {
            var pages = xyz.xenondevs.invui.gui.PagedGui.itemsBuilder()
                    .setStructure("x x x x x x x x x", "x x x x x x x x x", "x x x x x x x x x",
                            "x x x x x x x x x", "x x x x x x x x x", ". . . . . . . . .")
                    .addIngredient('x', xyz.xenondevs.invui.gui.Markers.CONTENT_LIST_SLOT_HORIZONTAL)
                    .setContent(fields.stream()
                            .filter(field -> !isModuleEnabled(field)).<xyz.xenondevs.invui.item.Item>map(
                                    field -> fieldItem(editor, messages, navigator, session,
                                            field, category))
                            .toList())
                    .build();
            fields.stream().filter(ServerConfigGui::isModuleEnabled).findFirst().ifPresent(field -> pages
                    .setItem(SLOT_MODULE_ENABLED, fieldItem(editor, messages, navigator, session, field, category)));
            pages.setItem(51, pageItem(pages, messages, -1));
            pages.setItem(52, pageItem(pages, messages, 1));
            pages.setItem(SLOT_BACK, backItem(messages, navigator, true));
            return pages;
        }
        Gui gui = Gui.empty(9, 6);
        int row = 0;
        for (List<ConfigField> group : fieldGroups(fields).values()) {
            for (int column = 0; column < group.size(); column++) {
                ConfigField field = group.get(column);
                gui.setItem(
                        groupSlot(row, column),
                        fieldItem(editor, messages, navigator, session, field, category));
            }
            row++;
        }
        for (ConfigField field : fields) {
            if (isModuleEnabled(field)) {
                gui.setItem(
                        SLOT_MODULE_ENABLED,
                        fieldItem(editor, messages, navigator, session, field, category));
            }
        }
        gui.setItem(SLOT_BACK, backItem(messages, navigator, true));
        return gui;
    }

    private static AbstractItem pageItem(xyz.xenondevs.invui.gui.PagedGui<?> pages, MessageService messages,
            int direction) {
        return new AbstractItem() {
            @Override
            public ItemProvider getItemProvider(Player viewer) {
                return new ItemWrapper(named(Material.ARROW,
                        messages.renderFor(viewer,
                                direction < 0 ? "server-config.previous-page" : "server-config.next-page")));
            }

            @Override
            public void handleClick(ClickType clickType, Player viewer, Click click) {
                int page = pages.getPage() + direction;
                if (page >= 0 && page < pages.getPageCount()) {
                    pages.setPage(page);
                }
            }
        };
    }

    // ------------------------------------------------------------------
    // Item factories
    // ------------------------------------------------------------------

    /** The language key for a category label. */
    static String categoryKey(String category) {
        return "server-config.category." + category;
    }

    /** The language key for a field label. */
    static String fieldKey(ConfigField field) {
        return fieldKey(labelSlug(field));
    }

    private static String fieldKey(String slug) {
        return "server-config.field." + slug;
    }

    private static AbstractItem categoryItem(
            ServerConfigService editor,
            MessageService messages,
            Navigator navigator,
            String category,
            int count,
            ConfigField toggle) {
        return new AbstractItem() {
            @Override
            public ItemProvider getItemProvider(Player viewer) {
                Component name = messages.renderFor(viewer, categoryKey(category))
                        .color(NamedTextColor.WHITE)
                        .append(Component.text(" (" + count + ")")
                                .color(NamedTextColor.DARK_GRAY));

                Object current = toggle == null ? null : editor.current(toggle);
                if (current != null && !Boolean.TRUE.equals(current)) {
                    name = name.append(messages.renderFor(viewer, "server-config.category-disabled"));
                }

                return new ItemWrapper(named(categoryMaterial(category), name));
            }

            @Override
            public void handleClick(ClickType clickType, Player player, Click click) {
                navigator.openServerConfig(player, ServerConfigPage.of(category));
            }
        };
    }

    private static AbstractItem fieldItem(
            ServerConfigService editor,
            MessageService messages,
            Navigator navigator,
            ServerConfigSession session,
            ConfigField field,
            String category) {
        return new AbstractItem() {
            @Override
            public ItemProvider getItemProvider(Player viewer) {
                Object current = editor.current(field);
                return new ItemWrapper(fieldStack(field, current, messages, viewer));
            }

            @Override
            public void handleClick(ClickType clickType, Player player, Click click) {
                if (isParticle(field)) {
                    navigator.pickParticle(
                            player,
                            particle -> {
                                applyResult(
                                        messages,
                                        session,
                                        player,
                                        field,
                                        editor.edit(field, particle.name()));
                                navigator.openServerConfig(player, ServerConfigPage.of(category));
                            },
                            () -> navigator.openServerConfig(
                                    player, ServerConfigPage.of(category)));
                    return;
                }
                if (field.type() == de.kreiscraft.core.config.ConfigFieldType.STRING_LIST
                        || field.type() == de.kreiscraft.core.config.ConfigFieldType.INT_LIST) {
                    navigator.openListEditor(player, field, ServerConfigPage.of(category));
                    return;
                }
                if (ServerConfigControls.isTextEntry(field)) {
                    navigator.openStringEditor(player, field, ServerConfigPage.of(category));
                    return;
                }
                Object current = editor.current(field);
                Object target =
                        clickType.isRightClick()
                                ? ServerConfigControls.previous(field, current, player)
                                : ServerConfigControls.next(field, current, player);
                applyResult(messages, session, player, field, editor.edit(field, target));
                notifyWindows();
            }
        };
    }

    private static boolean isParticle(ConfigField field) {
        return field.path().equals(ServerConfigSchema.EFFECTS_DEFAULT_PARTICLE_PATH);
    }

    private static void applyResult(
            MessageService messages,
            ServerConfigSession session,
            Player player,
            ConfigField field,
            ConfigEditResult result) {
        if (result instanceof ConfigEditResult.Applied) {
            session.recordApplied(field);
        } else if (result instanceof ConfigEditResult.Rejected rejected) {
            messages.send(player, "server-config.edit-rejected", "reason", rejected.reason());
        } else if (result instanceof ConfigEditResult.Failed) {
            messages.send(player, "server-config.edit-failed");
        }
    }

    private static AbstractItem backItem(
            MessageService messages, Navigator navigator, boolean toCategories) {
        return new AbstractItem() {
            @Override
            public ItemProvider getItemProvider(Player viewer) {
                return new ItemWrapper(
                        named(Material.ARROW, messages.renderFor(viewer, "settings-gui.back")));
            }

            @Override
            public void handleClick(ClickType clickType, Player player, Click click) {
                if (toCategories) {
                    navigator.openServerConfig(player, ServerConfigPage.root());
                } else {
                    navigator.openSettingsRoot(player);
                }
            }
        };
    }

    // ------------------------------------------------------------------
    // Labels and values (package-private for tests)
    // ------------------------------------------------------------------

    /** The language slug used to look up a field's label. */
    static String labelSlug(ConfigField field) {
        List<Object> path = field.path();
        if (path.size() >= 3 && "enabled".equals(String.valueOf(path.get(2)))) {
            return "module-enabled";
        }
        return path.stream().skip(1).map(String::valueOf).collect(Collectors.joining("-"));
    }

    private static boolean isModuleEnabled(ConfigField field) {
        return field.moduleEnabled();
    }

    private static Map<String, List<ConfigField>> fieldGroups(List<ConfigField> fields) {
        Map<String, List<ConfigField>> groups = new LinkedHashMap<>();
        for (ConfigField field : fields) {
            if (!isModuleEnabled(field)) {
                groups.computeIfAbsent(groupOf(field), ignored -> new ArrayList<>()).add(field);
            }
        }
        return groups;
    }

    private static String groupOf(ConfigField field) {
        String key = String.valueOf(field.path().get(field.path().size() - 1));
        if (key.startsWith("spawn-explosion-")) {
            return "spawn";
        }
        if (key.startsWith("half-health-explosion-")) {
            return "half-health";
        }
        if (key.startsWith("death-explosion-")) {
            return "death";
        }
        return field.path().size() > 3 ? String.valueOf(field.path().get(2)) : "general";
    }

    /** Representative icon for each module/core section. */
    static Material categoryMaterial(String category) {
        return switch (category) {
            case "core" -> Material.COMMAND_BLOCK;
            case "admin" -> Material.ENDER_PEARL;
            case "ai-chat" -> Material.LECTERN;
            case "api" -> Material.REDSTONE_TORCH;
            case "anti-cheat" -> Material.SHIELD;
            case "bedrock" -> Material.BEDROCK;
            case "chat-format" -> Material.WRITABLE_BOOK;
            case "clickthrough" -> Material.ENDER_CHEST;
            case "combat" -> Material.IRON_SWORD;
            case "dragon-egg" -> Material.DRAGON_EGG;
            case "effects" -> Material.BLAZE_POWDER;
            case "firework" -> Material.FIREWORK_ROCKET;
            case "invsee" -> Material.BARREL;
            case "jail" -> Material.IRON_BARS;
            case "motd" -> Material.OAK_SIGN;
            case "positions" -> Material.COMPASS;
            case "reboot" -> Material.CLOCK;
            case "settings-gui" -> Material.NETHER_STAR;
            case "sign-color" -> Material.OAK_SIGN;
            case "sit" -> Material.WHITE_CUSHION;
            case "spawn" -> Material.RECOVERY_COMPASS;
            case "start-sequence" -> Material.DRAGON_EGG;
            case "status" -> Material.NAME_TAG;
            case "tablist" -> Material.PLAYER_HEAD;
            case "update-mode" -> Material.REDSTONE_LAMP;
            case "wither" -> Material.WITHER_SKELETON_SKULL;
            case "shattered-crown" -> Material.DRAGON_HEAD;
            case "world-mgmt" -> Material.END_PORTAL_FRAME;
            default -> Material.PAPER;
        };
    }

    /** The localized label for a field. */
    static Component label(ConfigField field, MessageService messages, Player viewer) {
        String slug = labelSlug(field);
        if (slug.equals("module-enabled")) {
            return messages.renderFor(
                    viewer,
                    "server-config.field.module-enabled",
                    "module",
                    humanize(String.valueOf(field.path().get(1))))
                    .colorIfAbsent(NamedTextColor.GRAY);
        }
        return messages.renderFor(viewer, fieldKey(slug)).colorIfAbsent(NamedTextColor.GRAY);
    }

    /** The current value rendered for display. */
    @SuppressWarnings("unchecked")
    static Component value(
            ConfigField field, Object current, MessageService messages, Player viewer) {
        if (current == null) {
            return messages.renderFor(viewer, "server-config.value-none")
                    .colorIfAbsent(NamedTextColor.DARK_GRAY);
        }
        return switch (field.type()) {
            case BOOLEAN -> messages.renderFor(
                    viewer,
                    ((Boolean) current)
                            ? "server-config.value-on"
                            : "server-config.value-off")
                    .colorIfAbsent(Boolean.TRUE.equals(current) ? NamedTextColor.GREEN : NamedTextColor.RED);
            case LOCATION -> Component.text(formatLocation((Location) current), NamedTextColor.AQUA);
            case STRING_LIST -> Component.text(String.join(", ", (List<String>) current), NamedTextColor.AQUA);
            default -> Component.text(String.valueOf(current), NamedTextColor.AQUA);
        };
    }

    private static Component name(
            ConfigField field, Object current, MessageService messages, Player viewer) {
        return label(field, messages, viewer)
                .append(Component.text(": ").color(NamedTextColor.GRAY))
                .append(value(field, current, messages, viewer));
    }

    private static ItemStack fieldStack(
            ConfigField field, Object current, MessageService messages, Player viewer) {
        Component displayName = name(field, current, messages, viewer);
        ItemStack stack;
        if (field.path().equals(CORE_LANGUAGE_PATH)) {
            PlayerLanguage language = PlayerLanguage.fromCode(String.valueOf(current))
                    .orElse(PlayerLanguage.DE);
            stack = SettingsGui.flagHead(language, displayName);
        } else if (isModuleEnabled(field)) {
            stack = named(
                    Boolean.TRUE.equals(current)
                            ? Material.LIME_STAINED_GLASS_PANE
                            : Material.RED_STAINED_GLASS_PANE,
                    displayName);
        } else {
            stack = named(material(field, current), displayName);
        }

        if (field.lifecycle().restartRequired()) {
            Component lifecycle = messages.renderFor(viewer, field.lifecycle().messageKey())
                    .colorIfAbsent(field.hotReloadable() ? NamedTextColor.GREEN : NamedTextColor.RED)
                    .decoration(TextDecoration.ITALIC, false);
            stack.editMeta(meta -> meta.lore(List.of(lifecycle)));
        }
        return stack;
    }

    /** The icon material for a field, reflecting its type and boolean state. */
    static Material material(ConfigField field, Object current) {
        return switch (field.type()) {
            case BOOLEAN -> Boolean.TRUE.equals(current) ? Material.LIME_DYE : Material.RED_DYE;
            case INTEGER -> Material.REPEATER;
            case DOUBLE -> Material.COMPARATOR;
            case DURATION -> Material.CLOCK;
            case ENUM -> Material.BOOK;
            case MATERIAL -> Material.STONE;
            case LOCATION -> Material.COMPASS;
            case STRING -> Material.NAME_TAG;
            case STRING_LIST, INT_LIST -> Material.WRITABLE_BOOK;
        };
    }

    static String formatLocation(Location location) {
        String world = location.getWorld() != null ? location.getWorld().getName() : "?";
        return world
                + " "
                + Math.round(location.getX())
                + ", "
                + Math.round(location.getY())
                + ", "
                + Math.round(location.getZ());
    }

    /** Turns a module id such as {@code chat-format} into {@code Chat Format}. */
    static String humanize(String id) {
        String[] words = WORD_SPLIT.split(id);
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    private static ItemStack named(Material material, Component displayName) {
        ItemStack stack = new ItemStack(material);
        stack.editMeta(meta -> meta.displayName(displayName.decoration(TextDecoration.ITALIC, false)));
        return stack;
    }
}
