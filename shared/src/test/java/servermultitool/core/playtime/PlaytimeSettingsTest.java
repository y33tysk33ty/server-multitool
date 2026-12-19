package servermultitool.core.playtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.config.SettingsLoader;
import servermultitool.core.playtime.PlaytimeSettings.Provider;

class PlaytimeSettingsTest {
    @TempDir
    Path dir;

    private final List<String> warnings = new ArrayList<>();

    private Path file() {
        return dir.resolve("servermultitool").resolve("playtime.json");
    }

    private PlaytimeSettings load() {
        return SettingsLoader.tryLoad(dir.resolve("servermultitool"), Map.of("playtime", new PlaytimeSettingsParser()),
                Optional.empty(), warnings::add).settings().moduleSettings("playtime", PlaytimeSettings.class);
    }

    private PlaytimeSettings load(String json) throws IOException {
        Files.createDirectories(file().getParent());
        Files.writeString(file(), json);
        return load();
    }

    @Test
    void emptyFileGivesDefaultsAndWritesEveryKeyWithHelp() throws IOException {
        PlaytimeSettings s = load();
        assertEquals(PlaytimeSettings.DEFAULTS, s);
        assertEquals(300, s.afkAfterSeconds());
        assertTrue(s.afkMessages());
        assertEquals(5.0, s.cameraTurnDegrees());
        assertFalse(s.removeIdleTimeBeforeAfk());
        assertEquals(300, s.saveIntervalSeconds());
        assertEquals(Provider.AUTO, s.rankProvider());
        assertEquals("", s.giveRankCommand());
        assertEquals(List.of(), s.milestones());
        assertEquals(900, s.salary().periodSeconds());
        assertFalse(s.salary().active());
        assertTrue(warnings.isEmpty(), warnings.toString());

        String text = Files.readString(file());
        String[] lines = text.split("\n");
        for (String key : List.of("afkAfterSeconds", "afkMessages", "cameraTurnDegrees", "removeIdleTimeBeforeAfk",
                "saveIntervalSeconds", "mod", "giveCommand", "milestones", "enabled", "every", "payCommand", "message",
                "amounts")) {
            int at = -1;
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].strip().startsWith("\"" + key + "\":")) {
                    at = i;
                }
            }
            assertTrue(at > 0 && lines[at - 1].strip().startsWith("//"), key + " in " + text);
        }
        assertTrue(text.contains("active time"), "the header says what the tool does: " + text);
        assertEquals(s, load());
        assertEquals(text, Files.readString(file()), "reading it again changes nothing");
    }

    @Test
    void everythingCanBeSet() throws IOException {
        PlaytimeSettings s = load("""
                {
                  "afkAfterSeconds": 600, "afkMessages": false, "cameraTurnDegrees": 2.5,
                  "removeIdleTimeBeforeAfk": true, "saveIntervalSeconds": 60,
                  "ranks": { "mod": "LuckPerms", "giveCommand": "setrank {player} {rank}" },
                  "milestones": [
                    { "time": "5m", "rank": "player", "message": "&aHi", "commands": ["say {player}"] }
                  ],
                  "salary": { "enabled": true, "every": "1h", "payCommand": "eco give {player} {amount}",
                    "message": "", "amounts": { "player": 10, "vip": 12.50 } }
                }
                """);
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(new PlaytimeSettings(600, false, 2.5, true, 60, Provider.LUCKPERMS, "setrank {player} {rank}",
                List.of(new Milestone(300, "player", "&aHi", List.of("say {player}"))),
                new SalaryConfig(true, 3600, "eco give {player} {amount}", "",
                        Map.of("player", new BigDecimal("10"), "vip", new BigDecimal("12.5")))), s);
        assertTrue(s.salary().active());
    }

    @Test
    void milestonesAreSortedAndBadOnesSkippedOneByOne() throws IOException {
        PlaytimeSettings s = load("""
                { "milestones": [
                  { "time": "10h", "rank": "player_plus" },
                  { "time": "soon", "rank": "typo" },
                  { "time": "5m", "rank": "player" },
                  { "time": "20h", "rank": "player" },
                  { "time": "30h" },
                  { "time": "40h", "rank": "x", "commands": "say hi" },
                  { "rank": "y" }
                ] }
                """);
        assertEquals(List.of("player", "player_plus"), s.milestones().stream().map(Milestone::rankId).toList());
        assertEquals(5, warnings.size(), warnings.toString());
        for (int n : new int[] {2, 4, 5, 6, 7}) {
            assertTrue(warnings.stream().anyMatch(w -> w.contains("milestones entry " + n + " ")), n + ": " + warnings);
        }
    }

    @Test
    void milestoneWithoutRankNeedsAMessageOrCommand() throws IOException {
        PlaytimeSettings s = load("""
                { "milestones": [ { "time": "5m", "message": "Welcome!" }, { "time": "6m", "commands": ["say hi"] } ] }
                """);
        assertEquals(List.of("time:300", "time:360"), s.milestones().stream().map(Milestone::key).toList());
        assertEquals("player", new Milestone(300, "player", "", List.of()).key());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void wrongAmountIsSkippedOthersKept() throws IOException {
        PlaytimeSettings s = load("""
                { "salary": { "amounts": { "vip": "ten", "member": 5, "debt": -1, "huge": 1e999 } } }
                """);
        assertEquals(Map.of("member", new BigDecimal("5")), s.salary().amounts());
        assertEquals(3, warnings.size(), warnings.toString());
    }

    @Test
    void salaryPeriodUnderAMinuteBecomesAMinute() throws IOException {
        assertEquals(60, load("{ \"salary\": { \"every\": \"30s\" } }").salary().periodSeconds());
        assertEquals(1, warnings.size(), warnings.toString());
        warnings.clear();
        assertEquals(900, load("{ \"salary\": { \"every\": \"often\" } }").salary().periodSeconds());
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void salaryIsInactiveWithoutAPayCommand() throws IOException {
        assertFalse(load("{ \"salary\": { \"enabled\": true, \"payCommand\": \"  \" } }").salary().active());
        assertFalse(load("{ \"salary\": { \"enabled\": false, \"payCommand\": \"pay\" } }").salary().active());
    }

    @Test
    void unknownRankModFallsBackToAutoWithOneWarning() throws IOException {
        assertEquals(Provider.AUTO, load("{ \"ranks\": { \"mod\": \"essentials\" } }").rankProvider());
        assertEquals(1, warnings.size(), warnings.toString());
        assertEquals(Provider.FTB_RANKS, load("{ \"ranks\": { \"mod\": \"ftb_ranks\" } }").rankProvider());
    }

    @Test
    void objectListSurvivesASaveAndReload() throws IOException {
        // missing keys are added, so the file is rewritten around the milestones
        PlaytimeSettings first = load("""
                { "milestones": [
                  { // my note
                    "time": "5m", "rank": "player", "commands": ["say \\"hi\\"", "give {player} cake"] },
                  { "time": "1h30m", "message": "Nice" }
                ] }
                """);
        String text = Files.readString(file());
        assertTrue(text.contains("afkAfterSeconds"), text);
        assertTrue(text.contains("// my note"), text);
        assertEquals(first, load());
        assertEquals(2, first.milestones().size());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }
}
