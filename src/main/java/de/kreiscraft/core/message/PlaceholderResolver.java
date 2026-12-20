package de.kreiscraft.core.message;

import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Server;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;

public final class PlaceholderResolver {

    private static final Pattern TOKEN = Pattern.compile("%([a-zA-Z_]+)%");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Server server;
    private final ZoneId zone;
    private final Clock clock;
    private final Clock zonedClock;

    public PlaceholderResolver(Server server, ZoneId zone, Clock clock) {
        this.server = server;
        this.zone = zone;
        this.clock = clock;
        this.zonedClock = clock.withZone(zone);
    }

    /**
     * The canonical server timezone ({@code core.timezone}). Absolute times shown to players and
     * operators are derived from this single zone.
     */
    public ZoneId zone() {
        return zone;
    }

    /**
     * The clock used to evaluate time-dependent placeholders. Exposed so commands that render
     * relative durations can compute "now" from the same clock the resolver uses, keeping tests
     * deterministic.
     */
    public Clock clock() {
        return clock;
    }

    public String resolveString(String template, Player context) {
        if (template.indexOf('%') < 0) {
            return template;
        }
        Matcher m = TOKEN.matcher(template);
        if (!m.find()) {
            return template;
        }
        StringBuilder out = new StringBuilder(template.length());
        int lastEnd = 0;
        do {
            out.append(template, lastEnd, m.start());
            String value = resolveOne(m.group(1), context);
            if (value != null) {
                out.append(value);
            } else {
                out.append(template, m.start(), m.end());
            }
            lastEnd = m.end();
        } while (m.find());
        out.append(template, lastEnd, template.length());
        return out.toString();
    }

    private String resolveOne(String key, Player context) {
        return switch (key) {
            case "player_name" -> context == null ? null : context.getName();
            case "server_players" -> String.valueOf(server.getOnlinePlayers().size());
            case "tps" -> formatTps(server.getTPS()[0]);
            case "system_time" -> LocalTime.now(zonedClock).format(TIME_FMT);
            case "ping" -> context == null ? null : String.valueOf(context.getPing());
            case "playtime" -> context == null ? null
                    : formatPlaytime(context.getStatistic(Statistic.PLAY_ONE_MINUTE));
            case "mspt" -> String.format(Locale.ROOT, "%.2f", server.getAverageTickTime());
            default -> null;
        };
    }

    /**
     * Formats TPS capped at 20.0 with exactly two decimal places (e.g. {@code "20.00"}).
     */
    private static String formatTps(double tps) {
        return String.format(Locale.ROOT, "%.2f", Math.min(20.0, tps));
    }

    /**
     * Formats a {@code PLAY_ONE_MINUTE} tick count as {@code HH:MM:SS}, matching the original tab
     * list display precision.
     */
    private static String formatPlaytime(int ticks) {
        long seconds = ticks / 20L;
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;
        StringBuilder sb = new StringBuilder(8);
        if (hours >= 0 && hours < 10) {
            sb.append('0');
        }
        sb.append(hours).append(':');
        if (minutes >= 0 && minutes < 10) {
            sb.append('0');
        }
        sb.append(minutes).append(':');
        if (secs >= 0 && secs < 10) {
            sb.append('0');
        }
        sb.append(secs);
        return sb.toString();
    }
}
