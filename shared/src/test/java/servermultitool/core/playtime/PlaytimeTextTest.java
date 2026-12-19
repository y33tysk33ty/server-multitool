package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.playtime.PlaytimeSettings.Provider;
import servermultitool.core.text.Texts;

class PlaytimeTextTest {
    @TempDir Path dir;
    private final PlaytimeText text = new PlaytimeText(Texts.loadDefault());
    private final List<Milestone> milestones = List.of(new Milestone(300, "player", "", List.of()),
            new Milestone(36_000, "player_plus", "", List.of()));
    private PlaytimeStore store;
    private PlayerRecord r;

    @BeforeEach
    void setUp() {
        store = PlaytimeStore.load(dir.resolve("p.json"), w -> { });
        r = store.getOrCreate(UUID.randomUUID(), "Alice");
    }

    private static String label(String id) {
        return id.equals("player_plus") ? "§a[Player+]§r" : id;
    }

    @Test
    void ownTimeNamesTheNextRankWithItsLabel() {
        r.setSeconds(9 * 3600);
        assertEquals("Active playtime: 9h. Next: §a[Player+]§r at 10h (1h to go).",
                text.time(r, milestones, PlaytimeTextTest::label));
    }

    @Test
    void everyMilestoneReached() {
        r.setSeconds(36_000);
        assertEquals("Active playtime: 10h. You have reached everything there is.",
                text.time(r, milestones, PlaytimeTextTest::label));
    }

    @Test
    void noMilestonesSetShowsOnlyTheTime() {
        r.setSeconds(60);
        assertEquals("Active playtime: 1m.", text.time(r, List.of(), PlaytimeTextTest::label));
    }

    @Test
    void milestoneWithoutRankShowsItsTime() {
        r.setSeconds(60);
        assertEquals("Active playtime: 1m. Next: a reward at 5m (4m to go).",
                text.time(r, List.of(new Milestone(300, "", "Hi", List.of())), PlaytimeTextTest::label));
    }

    @Test
    void topListIsNumberedAndEmptyListSaysSo() {
        r.setSeconds(60);
        store.getOrCreate(UUID.randomUUID(), "Bob").setSeconds(3600);
        assertEquals(List.of("Most active players:", "1. Bob: 1h", "2. Alice: 1m"), text.top(store.top(10)));
        assertEquals(List.of("No playtime recorded yet."), text.top(List.of()));
    }

    @Test
    void resetReplySaysRanksStay() {
        String reply = text.reset(r, "FTB Ranks");
        assertTrue(reply.contains("Alice") && reply.contains("Ranks") && reply.contains("stay")
                && reply.contains("FTB Ranks"), reply);
    }

    private static PlaytimeSettings settings(SalaryConfig salary) {
        return new PlaytimeSettings(300, true, 5, false, 300, Provider.AUTO, "",
                List.of(new Milestone(300, "player", "", List.of())), salary);
    }

    @Test
    void statusNamesTheRankModAfkTimeAndSalary() {
        String on = String.join("\n", text.status(settings(
                new SalaryConfig(true, 900, "eco give", "", Map.of("player", BigDecimal.ONE))), "LuckPerms"));
        assertTrue(on.contains("LuckPerms") && on.contains("AFK after 5m") && on.contains("every 15m"), on);
        String noCommand = String.join("\n", text.status(settings(new SalaryConfig(true, 900, "", "", Map.of())), "x"));
        assertTrue(noCommand.contains("payCommand"), noCommand);
        String off = String.join("\n", text.status(settings(new SalaryConfig(false, 900, "eco", "", Map.of())), "x"));
        assertTrue(off.contains("Salary: off"), off);
        assertFalse((on + noCommand + off).contains("{"), on + noCommand + off);
    }
}
