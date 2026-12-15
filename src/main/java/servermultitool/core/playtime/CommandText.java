package servermultitool.core.playtime;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fills a command's placeholders. */
public final class CommandText {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z]+)}");

    private CommandText() {
    }

    /** Replaces {player} {uuid} {rank} {time}; drops one leading '/'. */
    public static String fill(String template, String player, UUID uuid, String rankId, long seconds) {
        return fill(template, Map.of("player", player, "uuid", uuid.toString(), "rank", rankId,
                "time", TimeText.format(seconds)));
    }

    /** Replaces each {name} that has a value, in one pass, so a filled-in value is never filled again. */
    public static String fill(String template, Map<String, String> values) {
        String s = template.strip();
        if (s.startsWith("/")) {
            s = s.substring(1);
        }
        return PLACEHOLDER.matcher(s).replaceAll(m ->
                Matcher.quoteReplacement(values.getOrDefault(m.group(1), m.group())));
    }
}
