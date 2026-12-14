package de.kreiscraft.modules.api.stats;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import de.kreiscraft.core.message.MessageService;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.function.Supplier;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /stats reset} shows what would be wiped; {@code /stats reset confirm} from the same
 * sender within the window runs it.
 */
final class ResetSubcommand implements StatsSubcommand {

    static final String PERMISSION = "kreiscraft.api.stats.reset";
    static final long WINDOW_SECONDS = 30;

    private final Supplier<StatsReset> reset;
    private final ResetConfirmations confirmations;
    private final MessageService messages;

    /**
     * @param reset the reset, or {@code null} from the supplier while the stats feature is
     *     unavailable
     */
    ResetSubcommand(Supplier<StatsReset> reset, ResetConfirmations confirmations, MessageService messages) {
        this.reset = reset;
        this.confirmations = confirmations;
        this.messages = messages;
    }

    @Override
    public String permission() {
        return PERMISSION;
    }

    @Override
    public LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("reset")
                .requires(source -> source.getSender().hasPermission(PERMISSION))
                .executes(ctx -> {
                    preview(ctx.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.literal("confirm").executes(ctx -> {
                    confirm(ctx.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                }));
    }

    private void preview(CommandSender sender) {
        StatsReset current = reset.get();
        if (current == null) {
            messages.send(sender, "api.stats-reset-unavailable");
        } else if (current.isRunning()) {
            messages.send(sender, "api.stats-reset-running");
        } else {
            confirmations.ask(key(sender));
            messages.send(sender, "api.stats-reset-preview", "seconds", WINDOW_SECONDS);
        }
    }

    private void confirm(CommandSender sender) {
        StatsReset current = reset.get();
        if (current == null) {
            messages.send(sender, "api.stats-reset-unavailable");
        } else if (!confirmations.confirm(key(sender))) {
            messages.send(sender, "api.stats-reset-not-confirmed");
        } else if (current.start(report -> report(sender, report))) {
            messages.send(sender, "api.stats-reset-started");
        } else {
            messages.send(sender, "api.stats-reset-running");
        }
    }

    private void report(CommandSender sender, StatsReset.Report report) {
        if (report.error() != null) {
            messages.send(sender, "api.stats-reset-error", "error", report.error());
        } else {
            messages.send(sender, "api.stats-reset-done", "count", report.reset(), "backup",
                    report.backup().getFileName());
        }
        if (!report.failed().isEmpty()) {
            messages.send(sender, "api.stats-reset-failures", "players", String.join(", ", report.failed()));
        }
    }

    private static String key(CommandSender sender) {
        return sender instanceof Player player ? player.getUniqueId().toString() : "sender:" + sender.getName();
    }
}
