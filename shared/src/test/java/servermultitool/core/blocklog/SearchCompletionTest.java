package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SearchCompletionTest {
    private static final List<String> ONLINE = List.of("Steve", "alex", "Sam");
    private static final List<String> KEYS =
            List.of("player:", "time:", "radius:", "at:", "action:", "block:", "item:");

    private static SearchCompletion.Suggestions suggest(String typed) {
        return SearchCompletion.suggest(typed, ONLINE);
    }

    @Test
    void nothingTypedSuggestsEveryFilterKey() {
        SearchCompletion.Suggestions s = suggest("");
        assertEquals(0, s.start());
        assertEquals(KEYS, s.words());
    }

    @Test
    void nullTypedIsLikeNothingTyped() {
        assertEquals(KEYS, SearchCompletion.suggest(null, ONLINE).words());
    }

    @Test
    void partKeyNarrowsTheKeys() {
        SearchCompletion.Suggestions s = suggest("ti");
        assertEquals(0, s.start());
        assertEquals(List.of("time:"), s.words());
        assertEquals(List.of("at:", "action:"), suggest("A").words());
    }

    @Test
    void newWordAfterSpaceCompletesOnlyThatWord() {
        SearchCompletion.Suggestions s = suggest("time:2d ");
        assertEquals(8, s.start());
        assertEquals(KEYS, s.words());
        SearchCompletion.Suggestions r = suggest("time:2d  ra");
        assertEquals(9, r.start());
        assertEquals(List.of("radius:"), r.words());
    }

    @Test
    void actionValueSuggestsEveryActionFilterWord() {
        SearchCompletion.Suggestions s = suggest("time:2d action:");
        assertEquals(8, s.start());
        assertEquals(List.of("action:place", "action:break", "action:explosion", "action:kill", "action:death",
                "action:command", "action:put", "action:take", "action:container"), s.words());
        for (String w : s.words()) {
            assertTrue(Action.filterWord(w.substring("action:".length())).isPresent(), w);
        }
    }

    @Test
    void actionValuePrefixNarrows() {
        assertEquals(List.of("action:command", "action:container"), suggest("action:co").words());
        assertEquals(List.of("action:command", "action:container"), suggest("ACTION:Co").words());
        assertEquals(List.of(), suggest("action:zzz").words());
    }

    @Test
    void playerValueSuggestsOnlineNames() {
        assertEquals(List.of("player:alex", "player:Sam", "player:Steve"), suggest("player:").words());
        SearchCompletion.Suggestions s = suggest("action:break player:s");
        assertEquals(13, s.start());
        assertEquals(List.of("player:Sam", "player:Steve"), s.words());
    }

    @Test
    void otherValuesGetNoSuggestions() {
        assertEquals(List.of(), suggest("time:").words());
        assertEquals(List.of(), suggest("block:stone").words());
        assertEquals(List.of(), suggest("nosuch:x").words());
    }

    @Test
    void rollbackAndUndoNotSearchFilterWords() {
        List<String> words = suggest("action:").words();
        assertTrue(words.contains("action:place"));
        assertTrue(words.stream().noneMatch(w -> w.equals("action:rollback") || w.equals("action:undo")));
        assertEquals(List.of(), suggest("action:ro").words());
        assertEquals(List.of(), suggest("action:un").words());
    }
}
