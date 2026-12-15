package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class CommandRankConnectorTest {
    private final UUID id = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private final List<String> ran = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private int result = 1;
    private final CommandRankConnector c = new CommandRankConnector("/setrank {player} {rank} {uuid}", cmd -> {
        ran.add(cmd);
        return result;
    }, warnings::add, Texts.loadDefault());

    @Test
    void commandConnectorRunsOnceAndWarnsOnFailure() {
        assertEquals(RankConnector.Result.ADDED, c.give(id, "Alice", "vip"));
        assertEquals(List.of("setrank Alice vip " + id), ran);
        assertTrue(warnings.isEmpty());
        result = 0;
        assertEquals(RankConnector.Result.ADDED, c.give(id, "Alice", "gold"), "never repeated by itself");
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("setrank") && warnings.get(0).contains("gold")
                && warnings.get(0).contains("/activetime resetmilestones Alice"), warnings.get(0));
        assertFalse(warnings.get(0).contains("{"), warnings.get(0));
    }

    @Test
    void commandConnectorCantTellWhoHasARank() {
        assertEquals(Optional.empty(), c.has(id, "vip"));
        assertEquals("vip", c.label("vip"));
    }

    @Test
    void withoutARankModNothingIsGiven() {
        RankConnector none = new NoRankConnector(Texts.loadDefault());
        assertEquals(RankConnector.Result.UNAVAILABLE, none.give(id, "Alice", "vip"));
        assertEquals(Optional.empty(), none.has(id, "vip"));
        assertEquals("vip", none.label("vip"));
        assertFalse(none.describe().startsWith("playtime."), none.describe());
    }
}
