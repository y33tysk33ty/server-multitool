package servermultitool.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.CommentedConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigFileTest {
    @TempDir
    Path dir;

    private final List<String> warnings = new ArrayList<>();

    @Test
    void missingFileIsEmptyAndReadable() {
        ConfigFile.Loaded l = ConfigFile.load(dir.resolve("nope.json"), warnings::add);
        assertTrue(l.readable());
        assertTrue(l.config().isEmpty());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void brokenFileWarnsWithLineOnly() throws IOException {
        Path f = dir.resolve("config.json");
        Files.writeString(f, "{\n  \"secret\": \"https://discord.com/api/webhooks/1/abc\" oops\n}");
        ConfigFile.Loaded l = ConfigFile.load(f, warnings::add);
        assertFalse(l.readable());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("line 2"), warnings.get(0));
        assertTrue(warnings.get(0).contains("config.json"), warnings.get(0));
        assertFalse(warnings.get(0).contains("discord"), warnings.get(0));
    }

    @Test
    void saveIsAtomicAndWritesVersion() throws Exception {
        Path f = dir.resolve("sub").resolve("config.json");
        CommentedConfig c = Jsonc.parse("{\"a\": 1}");
        ConfigFile.save(f, c, "Header text.");
        try (Stream<Path> s = Files.list(f.getParent())) {
            assertEquals(List.of("config.json"), s.map(p -> p.getFileName().toString()).toList());
        }
        String text = Files.readString(f, StandardCharsets.UTF_8);
        assertTrue(text.indexOf("_configVersion") < text.indexOf("\"a\""), text);
        assertTrue(text.contains("// " + ConfigFile.VERSION_COMMENT), text);
        CommentedConfig back = Jsonc.parse(text);
        assertEquals(1, (int) back.get("_configVersion"));
        assertEquals(1, (int) back.get("a"));
    }

    @Test
    void rewriteKeepsEmojiAndOwnerValues() throws Exception {
        Path f = dir.resolve("config.json");
        Files.writeString(f, "﻿{\r\n  \"_configVersion\": 1,\r\n  // my note\r\n  \"icon\": \"🚨\",\r\n}\r\n",
                StandardCharsets.UTF_8);
        CommentedConfig c = ConfigFile.load(f, warnings::add).config();
        SectionReader r = new SectionReader(c, "", warnings::add);
        assertEquals("🚨", r.stringKey("icon", "x", "Icon."));
        assertEquals(7, r.intKey("added", 7, 1, 9, "1-9", "New one."));
        ConfigFile.save(f, c, "Header.");
        CommentedConfig back = ConfigFile.load(f, warnings::add).config();
        assertEquals("🚨", back.get("icon"));
        assertEquals("my note", back.getComment("icon"));
        assertEquals(7, (int) back.get("added"));
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void saveMovesVersionFirst() throws Exception {
        Path f = dir.resolve("config.json");
        ConfigFile.save(f, Jsonc.parse("{\"a\": 1, \"_configVersion\": 1}"), "");
        String text = Files.readString(f);
        assertTrue(text.indexOf("_configVersion") < text.indexOf("\"a\""), text);
    }

    @Test
    void unknownKeysWarnOnceWithNamesOnly() throws Exception {
        CommentedConfig c = Jsonc.parse("{\"_configVersion\": 1, \"known\": 1, \"a\": {\"b\": \"SECRETVALUE\"}, \"c\": 5}");
        ConfigFile.warnUnknownKeys(c, Set.of("known"), Set.of(), "config.json", warnings::add);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("a.b") && warnings.get(0).contains("c"), warnings.get(0));
        assertFalse(warnings.get(0).contains("SECRETVALUE"), warnings.get(0));
        assertFalse(warnings.get(0).contains("known,") || warnings.get(0).contains("_configVersion"), warnings.get(0));
    }

    @Test
    void webhooksAreFreeForm() throws Exception {
        CommentedConfig c = Jsonc.parse("{\"alerts\": {\"discord\": {\"webhooks\": {\"staff\": \"u\"}}}}");
        ConfigFile.warnUnknownKeys(c, Set.of(), Set.of("alerts.discord.webhooks"), "config.json", warnings::add);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }
}
