package servermultitool.core.statuscard;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** The text of every placeholder a card can use; {@code ""} for what is not known while offline. */
public final class CardValues {
    /** Every placeholder, in the order the settings file lists them. */
    public static final List<String> NAMES = List.of("server", "address", "motd", "loader", "minecraft", "mods",
            "online_players", "player_count", "max_players", "player_names",
            "tps", "mspt", "memory_used", "memory_max",
            "uptime", "started", "stopped", "world_day", "weather",
            "chat_today", "players_today", "peak_today", "chat_today_number", "players_today_number");

    private static final Pattern COLOUR_CODE = Pattern.compile("§.?");
    /** What Discord reads as formatting. */
    private static final Pattern FORMATTING = Pattern.compile("([\\\\*_~`|>\\[\\]()#])");
    private static final double GIGABYTE = 1L << 30;

    private CardValues() {
    }

    /** {@code maxNames}: how many player names to list. */
    public static Map<String, String> online(CardFacts f, DayStats s, Instant now, int maxNames) {
        Map<String, String> v = always(f, s);
        v.put("online_players", f.players() + "/" + f.maxPlayers());
        v.put("player_count", Integer.toString(f.players()));
        v.put("max_players", Integer.toString(f.maxPlayers()));
        v.put("player_names", names(f.names(), maxNames));
        v.put("tps", tps(f.mspt(), f.tickRate()));
        v.put("mspt", oneDecimal(f.mspt()) + " ms");
        v.put("memory_used", gigabytes(f.memoryUsed()));
        v.put("memory_max", gigabytes(f.memoryMax()));
        v.put("uptime", uptime(Duration.between(f.started(), now)));
        v.put("started", discordTime(f.started()));
        v.put("world_day", Long.toString(f.worldDay()));
        v.put("weather", f.weather());
        return v;
    }

    public static Map<String, String> offline(CardFacts f, DayStats s, Instant now) {
        Map<String, String> v = always(f, s);
        v.put("stopped", discordTime(now));
        return v;
    }

    /** Every name, filled with what is known online and offline. */
    private static Map<String, String> always(CardFacts f, DayStats s) {
        Map<String, String> v = new LinkedHashMap<>();
        for (String name : NAMES) {
            v.put(name, "");
        }
        v.put("server", f.server());
        v.put("address", f.address());
        v.put("motd", COLOUR_CODE.matcher(f.motd()).replaceAll("").strip());
        v.put("loader", f.loader());
        v.put("minecraft", f.minecraft());
        v.put("mods", Integer.toString(f.mods()));
        v.put("chat_today", count(s.chatMessages(), "chat message"));
        v.put("players_today", count(s.players(), "player"));
        v.put("peak_today", Integer.toString(s.peakOnline()));
        v.put("chat_today_number", Integer.toString(s.chatMessages()));
        v.put("players_today_number", Integer.toString(s.players()));
        return v;
    }

    private static String count(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }

    private static String names(List<String> all, int max) {
        List<String> sorted = all.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(max, sorted.size()); i++) {
            out.append(i == 0 ? "" : ", ").append(FORMATTING.matcher(sorted.get(i)).replaceAll("\\\\$1"));
        }
        if (sorted.size() > max) {
            out.append(", +").append(sorted.size() - max).append(" more");
        }
        return out.toString();
    }

    /** The rate the server aims for, unless a tick takes longer than that allows. */
    private static String tps(double mspt, double rate) {
        if (mspt * rate > 1000) {
            return oneDecimal(1000 / mspt);
        }
        return rate == Math.rint(rate) ? Long.toString((long) rate) : oneDecimal(rate);
    }

    private static String gigabytes(long bytes) {
        String n = oneDecimal(bytes / GIGABYTE);
        return (n.endsWith(".0") ? n.substring(0, n.length() - 2) : n) + " GB";
    }

    private static String oneDecimal(double d) {
        return String.format(Locale.ROOT, "%.1f", d);
    }

    /** Discord shows it as "2 hours ago" and keeps it right by itself. */
    private static String discordTime(Instant t) {
        return "<t:" + t.getEpochSecond() + ":R>";
    }

    /** "under a minute", "5 min", "2 h 0 min", "3 d 0 h 42 min". */
    private static String uptime(Duration d) {
        long minutes = d.toMinutes();
        if (minutes < 1) {
            return "under a minute";
        }
        long days = minutes / 1440;
        long hours = minutes / 60 % 24;
        long mins = minutes % 60;
        if (days > 0) {
            return days + " d " + hours + " h " + mins + " min";
        }
        return hours > 0 ? hours + " h " + mins + " min" : mins + " min";
    }
}
