package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.config.SettingsLoader;
import servermultitool.core.crash.CrashSettingsParser;
import servermultitool.core.module.ModuleSettingsParser;

class BlockLogSettingsTest {
    @TempDir
    Path dir;

    private final List<String> warnings = new ArrayList<>();

    private static Map<String, ModuleSettingsParser<?>> modules() {
        Map<String, ModuleSettingsParser<?>> m = new LinkedHashMap<>();
        m.put("crash_detective", new CrashSettingsParser());
        m.put("block_log", new BlockLogSettingsParser());
        return m;
    }

    private Path folder() {
        return dir.resolve("servermultitool");
    }

    private BlockLogSettings load() {
        return SettingsLoader.tryLoad(folder(), modules(), Optional.empty(), warnings::add).settings()
                .moduleSettings("block_log", BlockLogSettings.class);
    }

    private void write(String json) throws IOException {
        Files.createDirectories(folder());
        Files.writeString(folder().resolve("block-log.json"), json);
    }

    private String read(String file) throws IOException {
        return Files.readString(folder().resolve(file));
    }

    @Test
    void defaultsAreTheDocumentedOnes() {
        BlockLogSettings d = BlockLogSettings.DEFAULTS;
        assertEquals(14, d.retentionDays());
        assertTrue(d.logBlocks() && d.logKills() && d.logCommands() && d.logExplosions() && d.logContainers());
        assertEquals(List.of("msg", "tell", "w", "whisper", "teammsg", "tm", "r", "reply", "pm", "dm", "mail",
                "login", "l", "register", "reg", "changepassword", "password"), d.privateCommands());
        assertEquals(List.of(), d.alwaysLogKilledEntities());
        assertEquals(List.of(), d.ignoredWorlds());
        assertEquals(3, d.defaultSearchDays());
        assertEquals(10, d.defaultSearchRadius());
        assertTrue(d.saveContents());
        assertEquals(500, d.contentsMaxMB());
        assertEquals(500L * 1024 * 1024, d.contentsMaxBytes());
        assertEquals(256, d.contentsMaxKBPerBlock());
        assertEquals(200_000, d.rollbackMaxRecords());
        assertEquals(2, d.rollbackMillisPerTick());
    }

    @Test
    void freshFileHoldsDefaultsWithACommentOnEveryKey() throws IOException {
        assertEquals(BlockLogSettings.DEFAULTS, load());
        assertTrue(warnings.isEmpty(), warnings.toString());
        String text = read("block-log.json");
        for (String key : List.of("retentionDays", "logBlocks", "logKills", "logCommands", "logExplosions",
                "logContainers", "privateCommands", "alwaysLogKilledEntities", "ignoredWorlds", "defaultSearchDays",
                "defaultSearchRadius", "saveContents", "contentsMaxMB", "contentsMaxKBPerBlock", "rollbackMaxRecords",
                "rollbackMillisPerTick")) {
            String[] lines = text.split("\n");
            int at = -1;
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].trim().startsWith("\"" + key + "\"")) {
                    at = i;
                }
            }
            assertTrue(at > 0, "no " + key);
            assertTrue(lines[at - 1].trim().startsWith("//"), "no comment above " + key);
        }
        assertTrue(text.contains("Allowed: 1-3650. Default: 14."), text);
        assertTrue(text.contains("/smt reload"), text);
        assertTrue(text.contains("blocklog.db"), text);
        // a second load reads the same and does not complain
        assertEquals(BlockLogSettings.DEFAULTS, load());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void fileHasOnlyTheRollbackDiscordMessage() throws IOException {
        load();
        String text = read("block-log.json");
        assertTrue(text.contains("\"discordMessages\""), text);
        assertTrue(text.contains("\"rollback\": {"), text);
        assertTrue(text.contains("Discord messages"), text);
        // tools with alerts keep theirs
        String crash = read("crash-detective.json");
        assertTrue(crash.contains("\"discordMessages\""), crash);
        assertTrue(crash.contains("Discord messages"), crash);
    }

    @Test
    void zeroRetentionFallsBackWithOneWarning() throws IOException {
        write("{ \"retentionDays\": 0 }");
        assertEquals(14, load().retentionDays());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("block-log.json") && warnings.get(0).contains("retentionDays"),
                warnings.get(0));
    }

    @Test
    void outOfRangeSearchValuesFallBack() throws IOException {
        write("{ \"defaultSearchRadius\": 101, \"defaultSearchDays\": 3651 }");
        BlockLogSettings s = load();
        assertEquals(10, s.defaultSearchRadius());
        assertEquals(3, s.defaultSearchDays());
        assertEquals(2, warnings.size(), warnings.toString());
    }

    @Test
    void ownerValuesRoundTrip() throws IOException {
        write("{ \"retentionDays\": 30, \"logKills\": false, \"privateCommands\": [\"msg\", \"secret\"],"
                + " \"alwaysLogKilledEntities\": [\"minecraft:cow\", \"#minecraft:raiders\"],"
                + " \"ignoredWorlds\": [\"minecraft:the_nether\"], \"defaultSearchDays\": 7,"
                + " \"defaultSearchRadius\": 50 }");
        BlockLogSettings s = load();
        assertEquals(new BlockLogSettings(30, true, false, true, true, true, List.of("msg", "secret"),
                List.of("minecraft:cow", "#minecraft:raiders"), List.of("minecraft:the_nether"), 7, 50, true, 500,
                256, 200_000, 2), s);
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(s, load());
    }

    @Test
    void helpTextDescribesWhatIsRecordedAndTheRadiusRule() throws IOException {
        load();
        String text = read("block-log.json");
        assertTrue(text.contains("Record blocks placed and broken by players and machines (including buckets and"
                + " fire lit by players), and explosions."), text);
        assertFalse(text.contains("burn or change"), text);
        assertTrue(text.contains("A search with a player: filter and no radius: or at: covers all worlds."), text);
    }

    @Test
    void ignoredWorldsWithoutNamespaceGetMinecraft() throws IOException {
        write("{ \"ignoredWorlds\": [\"the_nether\", \"mod:mining\"] }");
        assertEquals(List.of("minecraft:the_nether", "mod:mining"), load().ignoredWorlds());
        assertEquals(List.of("minecraft:the_end"), new BlockLogSettings(14, true, true, true, true, true, List.of(),
                List.of(), List.of("the_end"), 3, 10, true, 500, 256, 200_000, 2).ignoredWorlds());
    }

    @Test
    void emptyPrivateCommandsListIsKept() throws IOException {
        write("{ \"privateCommands\": [] }");
        assertEquals(List.of(), load().privateCommands());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void contentsAndRollbackValuesRoundTrip() throws IOException {
        write("{ \"saveContents\": false, \"contentsMaxMB\": 2000, \"contentsMaxKBPerBlock\": 64,"
                + " \"rollbackMaxRecords\": 50000, \"rollbackMillisPerTick\": 5 }");
        BlockLogSettings s = load();
        assertFalse(s.saveContents());
        assertEquals(2000, s.contentsMaxMB());
        assertEquals(64, s.contentsMaxKBPerBlock());
        assertEquals(50_000, s.rollbackMaxRecords());
        assertEquals(5, s.rollbackMillisPerTick());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void outOfRangeContentsAndRollbackValuesFallBack() throws IOException {
        write("{ \"contentsMaxMB\": 0, \"contentsMaxKBPerBlock\": 0, \"rollbackMaxRecords\": 0,"
                + " \"rollbackMillisPerTick\": 51 }");
        BlockLogSettings s = load();
        assertEquals(500, s.contentsMaxMB());
        assertEquals(256, s.contentsMaxKBPerBlock());
        assertEquals(200_000, s.rollbackMaxRecords());
        assertEquals(2, s.rollbackMillisPerTick());
        assertEquals(4, warnings.size(), warnings.toString());
    }

    @Test
    void helpTextExplainsContentsAndRollbackSettings() throws IOException {
        load();
        String text = read("block-log.json");
        assertTrue(text.contains("Allowed: 1-1000000. Default: 500."), text);
        assertTrue(text.contains("Allowed: 1-16384. Default: 256."), text);
        assertTrue(text.contains("Allowed: 1-10000000. Default: 200000."), text);
        assertTrue(text.contains("Allowed: 1-50. Default: 2."), text);
        assertTrue(text.contains("oldest saved contents are dropped first"), text);
    }
}
