package servermultitool.core.alert;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import servermultitool.core.config.SectionReader;

/** Reads the per-event {@code discordMessages} settings and checks their placeholders. */
public final class DiscordMessages {
    private static final Pattern WORD = Pattern.compile("\\{([A-Za-z]+)\\}");

    private static final Map<String, String> MEANINGS = Map.ofEntries(
            Map.entry("details", "the built-in message text"),
            Map.entry("fixes", "the built-in list of suggested fixes"),
            Map.entry("title", "the built-in title"),
            Map.entry("server", "the server name set by \"server\" in config.json"),
            Map.entry("mod", "the mod most likely to blame"),
            Map.entry("cause", "the culprit: the mod and what in it was involved"),
            Map.entry("where", "the dimension and position"),
            Map.entry("repeats", "\"N crashes like this in D days\", or empty if it is the first"),
            Map.entry("seconds", "how many seconds the freeze or watchdog wait lasted"),
            Map.entry("stuck", "what the server was stuck in"),
            Map.entry("player", "a player who was nearby (for rollback: the player whose changes were rolled back)"),
            Map.entry("signs", "the list of warning signs seen before the run ended"),
            Map.entry("percent", "the suspect's share of the tick time, in percent"),
            Map.entry("mspt", "the average tick time in milliseconds"),
            Map.entry("report", "the report file name"),
            Map.entry("staff", "the staff member who ran it (or console)"),
            Map.entry("count", "how many changes were made"));

    private DiscordMessages() {
    }

    public static Map<AlertEvent, DiscordMessage> read(SectionReader r, List<AlertEvent> events) {
        Map<AlertEvent, DiscordMessage> out = new LinkedHashMap<>();
        for (AlertEvent e : events) {
            SectionReader s = r.section(prefix(r, e));
            boolean enabled = s.boolKey("enabled", true,
                    "Turn this alert's Discord message on or off. Off sends nothing to Discord for this event.\n"
                            + "Only sent if the alert also passes alerts.discord minSeverity in config.json"
                            + " (default WARNING), so INFO\n"
                            + "events like startupClean need minSeverity INFO." + eventNote(e));
            String webhook = s.stringKey("webhook", "",
                    "Which Discord channel gets this message: a name from webhooks in config.json, never a link.\n"
                            + "Empty = defaultWebhook.");
            String ping = s.stringKey("ping", "",
                    "Who to notify. Use <@&ROLE_ID> for a role, <@USER_ID> for a person, or @everyone or @here.\n"
                            + "A plain @Staff does not ping anyone.\n"
                            + "To get an ID: in Discord turn on Developer Mode, right-click the role or person, "
                            + "then Copy ID.\n"
                            + "Empty = no ping line, nobody is pinged.");
            String title = s.stringKey("title", "",
                    "The message title. You can use the placeholders listed under text. Write \\n for a new line.\n"
                            + "Empty = the built-in title.");
            String text = s.stringKey("text", "", textHelp(e));
            out.put(e, new DiscordMessage(enabled, webhook, ping, title, text));
        }
        r.sectionHelp("discordMessages",
                "Your own Discord message for each alert: on or off, which webhook, who to ping, title and text.\n"
                        + "Leave a part empty to keep the built-in one.");
        return out;
    }

    /** What the owner should know about when an event can reach Discord at all. */
    private static String eventNote(AlertEvent e) {
        return switch (e) {
            case LAG_HEALTHY -> "\nA lag check (/smt lag investigate) that finds the server healthy only goes to alerts.log and"
                    + " the\nperson who asked; it is never sent to Discord. /smt alert test lagHealthy shows this message.";
            case LAG_MANUAL -> "\nSent when staff run /smt lag investigate and the server is slow. If it is not slow, the"
                    + " result is\nlagHealthy, which only goes to alerts.log.";
            case ROLLBACK -> "\nSent when a Block Log rollback, or an undo of one, finishes (also when it is stopped"
                    + " early).\n{player} is the name given with player: in its filters, or empty for an area rollback.";
            case STARTUP_HARD_KILL_QUIET -> "\nA hard stop with no warning signs is only written to alerts.log; it is"
                    + " never sent to Discord.\n/smt alert test startupHardKillQuiet shows this message.";
            default -> "";
        };
    }

    private static String prefix(SectionReader r, AlertEvent e) {
        return "discordMessages." + e.id();
    }

    private static String textHelp(AlertEvent e) {
        StringBuilder sb = new StringBuilder(
                "The message body. Empty = the built-in text. Write \\n for a new line.\n"
                        + "These placeholders are filled in:");
        for (String p : AlertEvent.ALWAYS) {
            sb.append("\n{").append(p).append("} = ").append(MEANINGS.get(p));
        }
        for (String p : e.placeholders()) {
            sb.append("\n{").append(p).append("} = ").append(MEANINGS.get(p));
        }
        return sb.toString();
    }

    /** The {@code {words}} in ping, title or text that this event does not provide. */
    public static Set<String> unknownPlaceholders(DiscordMessage m, AlertEvent e) {
        Set<String> out = new LinkedHashSet<>();
        for (String part : new String[] {m.ping(), m.title(), m.text()}) {
            Matcher x = WORD.matcher(part == null ? "" : part);
            while (x.find()) {
                String w = x.group(1);
                if (!AlertEvent.ALWAYS.contains(w) && !e.placeholders().contains(w)) {
                    out.add(w);
                }
            }
        }
        return out;
    }
}
