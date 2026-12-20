package servermultitool.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SectionReaderTest {
    @TempDir
    Path dir;

    private final List<String> warnings = new ArrayList<>();

    private SectionReader reader(CommentedConfig c) {
        return new SectionReader(c, "modules.lag_detective", warnings::add);
    }

    private static CommentedConfig emptyConfig() {
        try {
            return Jsonc.parse("{}");
        } catch (JsoncException e) {
            throw new AssertionError(e);
        }
    }

    private CommentedConfig parse(String toml) {
        return new com.electronwill.nightconfig.toml.TomlParser().parse(toml);
    }

    @Test
    void missingKeyWritesDefaultWithComment() throws IOException {
        Path f = dir.resolve("c.toml");
        try (CommentedFileConfig c = CommentedFileConfig.builder(f).sync().preserveInsertionOrder().build()) {
            assertEquals(10, reader(c).intKey("sustainedSeconds", 10, 3, 300, "3-300 seconds"));
            c.save();
        }
        String text = Files.readString(f);
        assertTrue(text.contains("sustainedSeconds = 10"), text);
        assertTrue(text.contains("# 3-300 seconds"), text);
        assertTrue(text.contains("[modules.lag_detective]") || text.contains("[modules]"), text);
        assertTrue(warnings.isEmpty());
    }

    @Test
    void outOfRangeWarnsOnceAndUsesDefault() {
        CommentedConfig c = parse("[modules.lag_detective]\nsustainedSeconds = 1\n");
        assertEquals(10, reader(c).intKey("sustainedSeconds", 10, 3, 300, "3-300 seconds"));
        assertEquals(List.of("config: modules.lag_detective.sustainedSeconds = 1 is out of range (3-300 seconds),"
                + " using default 10"), warnings);
    }

    @Test
    void doubleKeyAcceptsIntegerAndRejectsText() {
        CommentedConfig c = parse("[modules.lag_detective]\na = 3\nb = \"x\"\n");
        SectionReader r = reader(c);
        assertEquals(3.0, r.doubleKey("a", 1.5, 0, 10, "0-10"));
        assertTrue(warnings.isEmpty());
        assertEquals(1.5, r.doubleKey("b", 1.5, 0, 10, "0-10"));
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void stringListKeyRejectsNonStringItems() {
        CommentedConfig c = parse("[modules.lag_detective]\nl = [\"a\", 1]\nok = [\"a\", \"b\"]\n");
        SectionReader r = reader(c);
        assertEquals(List.of("a", "b"), r.stringListKey("ok", List.of(), "names"));
        assertEquals(List.of("d"), r.stringListKey("l", List.of("d"), "names"));
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void helpCommentHasAllowedAndDefault() {
        CommentedConfig c = emptyConfig();
        new SectionReader(c, "", warnings::add).intKey("x", 15, 5, 600, "5-600", "Seconds without a tick before alerting.");
        assertEquals("Seconds without a tick before alerting.\nAllowed: 5-600. Default: 15.", c.getComment("x"));
    }

    @Test
    void existingKeyWithoutCommentGetsHelpButOwnerCommentStays() {
        CommentedConfig c = emptyConfig();
        c.set("a", 1);
        c.set("b", 1);
        c.setComment("b", "mine");
        SectionReader r = new SectionReader(c, "", warnings::add);
        r.intKey("a", 15, 0, 9, "0-9", "Help a.");
        r.intKey("b", 15, 0, 9, "0-9", "Help b.");
        assertEquals("Help a.\nAllowed: 0-9. Default: 15.", c.getComment("a"));
        assertEquals("mine", c.getComment("b"));
        assertTrue(r.changed());
    }

    @Test
    void repairModeReplacesInvalidValue() {
        CommentedConfig c = emptyConfig();
        c.set("x", 2);
        SectionReader r = new SectionReader(c, "", warnings::add).repairing();
        assertEquals(15, r.intKey("x", 15, 5, 600, "5-600", "Help."));
        assertEquals(15, ((Number) c.get("x")).intValue());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(r.changed());
    }

    @Test
    void normalModeLeavesInvalidValue() {
        CommentedConfig c = emptyConfig();
        c.set("x", 2);
        new SectionReader(c, "", warnings::add).intKey("x", 15, 5, 600, "5-600", "Help.");
        assertEquals(2, ((Number) c.get("x")).intValue());
    }

    @Test
    void readPathsTracksSections() {
        CommentedConfig c = emptyConfig();
        SectionReader root = new SectionReader(c, "", warnings::add);
        root.boolKey("enabled", true, "On.");
        SectionReader sec = root.section("alerts.discord");
        sec.stringKey("defaultWebhook", "", "Link.");
        sec.objectKey("webhooks", "Named links.");
        assertEquals(java.util.Set.of("enabled", "alerts.discord.defaultWebhook", "alerts.discord.webhooks"),
                root.readPaths());
        assertEquals(root.readPaths(), sec.readPaths());
    }

    @Test
    void objectKeyReadsMapAddsMissingAndWarnsOnWrongType() {
        CommentedConfig c = emptyConfig();
        SectionReader r = new SectionReader(c, "", warnings::add);
        assertTrue(r.objectKey("hooks", "Named.").isEmpty());
        assertEquals("Named.", c.getComment("hooks"));
        c.set("hooks.staff", "v");
        assertEquals("v", r.objectKey("hooks", "Named.").get("staff"));
        c.set("bad", 5);
        assertTrue(r.objectKey("bad", "Named.").isEmpty());
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void objectListReadsObjectsAndSkipsTheRest() throws JsoncException {
        CommentedConfig c = Jsonc.parse("{\"list\": [{\"a\": 1, \"b\": \"x\"}, 5, {\"a\": 2}]}");
        SectionReader r = new SectionReader(c, "", warnings::add);
        assertEquals(List.of(java.util.Map.of("a", 1, "b", "x"), java.util.Map.of(), java.util.Map.of("a", 2)), r.objectListKey("list", "Help."));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("list entry 2"), warnings.get(0));
    }

    @Test
    void objectListMissingOrWrongTypeIsEmpty() throws JsoncException {
        CommentedConfig c = emptyConfig();
        assertEquals(List.of(), new SectionReader(c, "", warnings::add).objectListKey("list", "Help."));
        assertTrue(Jsonc.write(c, null).contains("// Help.\n  \"list\": []"), Jsonc.write(c, null));
        assertTrue(warnings.isEmpty());
        assertEquals(List.of(), new SectionReader(Jsonc.parse("{\"list\": {}}"), "", warnings::add)
                .objectListKey("list", "Help."));
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void objectListMissingGetsItsDefault() throws JsoncException {
        CommentedConfig c = emptyConfig();
        List<java.util.Map<String, Object>> def = List.of(java.util.Map.of("a", 1));
        assertEquals(def, new SectionReader(c, "", warnings::add).objectListKey("list", def, "Help."));
        assertTrue(Jsonc.write(c, null).contains("{ \"a\": 1 }"), Jsonc.write(c, null));
        assertEquals(List.of(), new SectionReader(Jsonc.parse("{\"list\": []}"), "", warnings::add)
                .objectListKey("list", def, "Help."));
        assertEquals(def, new SectionReader(Jsonc.parse("{\"list\": 5}"), "", warnings::add)
                .objectListKey("list", def, "Help."));
        assertEquals(1, warnings.size(), warnings.toString());
    }
}
