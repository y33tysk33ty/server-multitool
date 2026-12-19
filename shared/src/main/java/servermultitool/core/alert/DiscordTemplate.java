package servermultitool.core.alert;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import servermultitool.core.text.Texts;

/**
 * Turns an alert plus the owner's message into the final Discord parts. Only mentions written in the ping line can
 * notify anyone; placeholder values are inserted literally and never scanned again.
 */
public final class DiscordTemplate {
    static final int CONTENT_MAX = 2000;
    static final int TITLE_MAX = 256;
    static final int DESCRIPTION_MAX = 4096;
    private static final int MENTION_MAX = 100;

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)\\}");
    private static final Pattern USER = Pattern.compile("<@!?(\\d{1,20})>");
    private static final Pattern ROLE = Pattern.compile("<@&(\\d{1,20})>");
    private static final Pattern EVERYONE = Pattern.compile("@everyone|@here");

    /** The finished parts. {@code content} is empty when there is no ping line. */
    public record Rendered(String content, String title, String description,
                           List<String> userIds, List<String> roleIds, boolean everyone) {
    }

    private DiscordTemplate() {
    }

    public static Rendered render(Alert a, DiscordMessage m, String serverName, Texts t) {
        String server = serverName == null ? "" : serverName;
        String fixes = fixLines(a, t);
        String details = a.body() + (a.fixes().isEmpty() ? "" : "\n\n" + fixes);
        List<String> known = new ArrayList<>(AlertEvent.ALWAYS);
        a.event().ifPresent(e -> known.addAll(e.placeholders()));

        String title = isBlank(m.title()) ? a.title()
                : fill(m.title(), a, known, details, fixes, a.title(), server, false);
        String description;
        if (isBlank(m.text())) {
            description = details;
        } else {
            description = fill(m.text(), a, known, details, fixes, a.title(), server, false);
            if (!a.fixes().isEmpty() && !mentionsPlaceholder(m.text(), "details", "fixes")) {
                description = description + "\n\n" + fixes;
            }
        }
        String ping = m.ping() == null ? "" : m.ping();
        String content = isBlank(ping) ? "" : fill(ping, a, known, details, fixes, a.title(), server, true);

        return new Rendered(DiscordPayload.truncate(content, CONTENT_MAX), DiscordPayload.truncate(title, TITLE_MAX),
                DiscordPayload.truncate(description, DESCRIPTION_MAX),
                ids(USER, ping), ids(ROLE, ping), EVERYONE.matcher(ping).find());
    }

    private static String fixLines(Alert a, Texts t) {
        List<String> lines = new ArrayList<>();
        for (SuggestedFix fix : a.fixes()) {
            lines.add(t.get("alert.fix", fix.description()));
        }
        return String.join("\n", lines);
    }

    private static boolean mentionsPlaceholder(String text, String... names) {
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            for (String n : names) {
                if (m.group(1).equals(n)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Single left-to-right pass; inserted values are appended as is and never scanned again. In the ping line
     * ({@code pingLine}) an {@code @everyone}/{@code @here} inside an inserted value gets a zero-width space after the
     * {@code @}, so a value can never widen a ping the owner allowed.
     */
    private static String fill(String template, Alert a, List<String> known, String details, String fixes,
                               String title, String server, boolean pingLine) {
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            String name = m.group(1);
            out.append(template, last, m.start());
            if (!known.contains(name)) {
                out.append(m.group());
            } else {
                String value = switch (name) {
                    case "details" -> details;
                    case "fixes" -> fixes;
                    case "title" -> title;
                    case "server" -> server;
                    default -> a.values().getOrDefault(name, "");
                };
                out.append(pingLine ? EVERYONE.matcher(value).replaceAll(r -> "@​" + r.group().substring(1))
                        : value);
            }
            last = m.end();
        }
        out.append(template, last, template.length());
        return out.toString();
    }

    private static List<String> ids(Pattern p, String ping) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = p.matcher(ping);
        while (m.find() && found.size() < MENTION_MAX) {
            found.add(m.group(1));
        }
        return List.copyOf(found);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
