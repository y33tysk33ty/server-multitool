package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** What happened at a logged position. */
public enum Action {
    PLACE("place"),
    BREAK("break"),
    EXPLOSION("explosion"),
    KILL("kill"),
    DEATH("death"),
    COMMAND("command"),
    CONTAINER_PUT("put"),
    CONTAINER_TAKE("take"),
    /** Summary record of a rollback; not a search filter word. */
    ROLLBACK("rollback"),
    /** Summary record of an undone rollback; not a search filter word. */
    UNDO("undo");

    private final String id;

    Action(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /** True for the rollback and undo summary records, which searches can't filter on. */
    public boolean isSummary() {
        return this == ROLLBACK || this == UNDO;
    }

    /** Every word {@link #filterWord} accepts: each logged action's id, then {@code container}. */
    public static List<String> filterWords() {
        List<String> words = new ArrayList<>();
        for (Action a : values()) {
            if (!a.isSummary()) {
                words.add(a.id);
            }
        }
        words.add("container");
        return words;
    }

    /** Maps a search word to its actions; {@code container} means both put and take. */
    public static Optional<Set<Action>> filterWord(String word) {
        if (word == null) {
            return Optional.empty();
        }
        if (word.equals("container")) {
            return Optional.of(EnumSet.of(CONTAINER_PUT, CONTAINER_TAKE));
        }
        for (Action a : values()) {
            if (!a.isSummary() && a.id.equals(word)) {
                return Optional.of(EnumSet.of(a));
            }
        }
        return Optional.empty();
    }
}
