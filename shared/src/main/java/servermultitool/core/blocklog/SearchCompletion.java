package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Tab-completion for the filters of {@code /smt blocklog search}: completes only the last word typed. A word with
 * no colon yet gets the filter keys; {@code action:} gets the action words and {@code player:} the online names.
 */
public final class SearchCompletion {
    private static final List<String> KEYS =
            List.of("player:", "time:", "radius:", "at:", "action:", "block:", "item:");
    private static final String ACTION = "action:";
    private static final String PLAYER = "player:";

    private SearchCompletion() {
    }

    /** {@code words} replace the typed text from {@code start} (the start of the last word) to the end. */
    public record Suggestions(int start, List<String> words) {
        public Suggestions {
            words = List.copyOf(words);
        }
    }

    public static Suggestions suggest(String typed, Collection<String> onlineNames) {
        String text = typed == null ? "" : typed;
        int start = text.length();
        while (start > 0 && !Character.isWhitespace(text.charAt(start - 1))) {
            start--;
        }
        String word = text.substring(start);
        String lower = word.toLowerCase(Locale.ROOT);
        List<String> words = new ArrayList<>();
        if (word.indexOf(':') < 0) {
            for (String key : KEYS) {
                if (key.startsWith(lower)) {
                    words.add(key);
                }
            }
        } else if (lower.startsWith(ACTION)) {
            addMatching(words, ACTION, Action.filterWords(), lower.substring(ACTION.length()));
        } else if (lower.startsWith(PLAYER)) {
            List<String> names = new ArrayList<>(onlineNames);
            names.sort(String.CASE_INSENSITIVE_ORDER);
            addMatching(words, PLAYER, names, lower.substring(PLAYER.length()));
        }
        return new Suggestions(start, words);
    }

    private static void addMatching(List<String> out, String key, List<String> values, String lowerPrefix) {
        for (String v : values) {
            if (v.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                out.add(key + v);
            }
        }
    }
}
