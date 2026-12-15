package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Cuts the arguments off commands that may hold secrets or private messages before they are logged. */
public final class CommandPrivacy {
    private final List<String> privateNames;

    public CommandPrivacy(List<String> privateNames) {
        List<String> normalised = new ArrayList<>();
        for (String n : privateNames) {
            String name = n.strip();
            if (name.startsWith("/")) {
                name = name.substring(1).strip();
            }
            normalised.add(bareName(name));
        }
        this.privateNames = List.copyOf(normalised);
    }

    /**
     * For a private command (also when reached through {@code execute ... run}) returns the words
     * typed up to and including the command name. Otherwise returns the whole command without the
     * leading slash. Fails closed: after an {@code execute}, any word that is a private name
     * cuts the command right after it, even if the {@code run} could not be parsed.
     */
    public String trim(String rawCommand) {
        String cmd = rawCommand.strip();
        if (cmd.startsWith("/")) {
            cmd = cmd.substring(1).strip();
        }
        List<int[]> words = spans(cmd, false);
        List<int[]> tokens = spans(cmd, true);
        int i = 0;
        while (i < tokens.size()) {
            String word = text(cmd, tokens.get(i));
            if (isPrivate(word)) {
                return cmd.substring(0, tokens.get(i)[1]);
            }
            if (!bareName(word).equals("execute")) {
                break;
            }
            int run = -1;
            for (int j = i + 1; j < tokens.size() - 1; j++) {
                if (text(cmd, tokens.get(j)).equalsIgnoreCase("run")) {
                    run = j;
                    break;
                }
            }
            if (run < 0) {
                break;
            }
            i = run + 1;
        }
        if (!words.isEmpty() && bareName(text(cmd, words.get(0))).equals("execute")) {
            for (int[] w : words.subList(1, words.size())) {
                if (isPrivate(text(cmd, w))) {
                    return cmd.substring(0, w[1]);
                }
            }
        }
        return cmd;
    }

    private boolean isPrivate(String word) {
        return privateNames.contains(bareName(word));
    }

    private static String text(String s, int[] span) {
        return s.substring(span[0], span[1]);
    }

    private static String bareName(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        int colon = w.indexOf(':');
        return colon >= 0 ? w.substring(colon + 1) : w;
    }

    /**
     * Splits on whitespace. With {@code grouped}, whitespace inside double quotes or square/curly
     * brackets does not split (an unclosed group runs to the end).
     */
    private static List<int[]> spans(String s, boolean grouped) {
        List<int[]> spans = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            if (Character.isWhitespace(s.charAt(i))) {
                i++;
                continue;
            }
            int start = i;
            int depth = 0;
            boolean quoted = false;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (!grouped) {
                    if (Character.isWhitespace(c)) {
                        break;
                    }
                } else if (quoted) {
                    if (c == '\\' && i + 1 < s.length()) {
                        i++;
                    } else if (c == '"') {
                        quoted = false;
                    }
                } else if (c == '"') {
                    quoted = true;
                } else if (c == '[' || c == '{') {
                    depth++;
                } else if ((c == ']' || c == '}') && depth > 0) {
                    depth--;
                } else if (depth == 0 && Character.isWhitespace(c)) {
                    break;
                }
                i++;
            }
            spans.add(new int[] {start, i});
        }
        return spans;
    }
}
