package servermultitool.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.CommentedConfig;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class JsoncTest {
    @Test
    void parsesNestedObjectsArraysAndTypes() throws Exception {
        CommentedConfig c = Jsonc.parse(
                "{\"a\":1,\"b\":3000000000,\"c\":1.5,\"d\":true,\"e\":\"x\",\"f\":[1,\"y\"],\"g\":{\"h\":2}}");
        assertEquals(Integer.valueOf(1), c.get(List.of("a")));
        assertEquals(Long.valueOf(3000000000L), c.get(List.of("b")));
        assertEquals(Double.valueOf(1.5), c.get(List.of("c")));
        assertEquals(Boolean.TRUE, c.get(List.of("d")));
        assertEquals("x", c.get(List.of("e")));
        assertEquals(new ArrayList<>(List.of(1, "y")), c.get(List.of("f")));
        assertEquals(Integer.valueOf(2), c.get(List.of("g", "h")));
        assertTrue(c.get(List.of("g")) instanceof CommentedConfig);
    }

    @Test
    void keepsInsertionOrderAndDottedKeys() throws Exception {
        CommentedConfig c = Jsonc.parse("{\"z\":1,\"a\":2,\"m.n\":3,\"b\":4}");
        List<String> keys = new ArrayList<>();
        c.entrySet().forEach(e -> keys.add(e.getKey()));
        assertEquals(List.of("z", "a", "m.n", "b"), keys);
        assertEquals(Integer.valueOf(3), c.get(List.of("m.n")));
    }

    @Test
    void commentsAttachToNextKey() throws Exception {
        CommentedConfig c = Jsonc.parse("{\n// one\n/* two */\n\"k\": 1}");
        assertEquals("one\ntwo", c.getComment(List.of("k")));
    }

    @Test
    void duplicateKeyLastWins() throws Exception {
        CommentedConfig c = Jsonc.parse("{\"k\":1,\"k\":2}");
        assertEquals(Integer.valueOf(2), c.get(List.of("k")));
    }

    @Test
    void bomCrlfTrailingCommaAndEmoji() throws Exception {
        CommentedConfig c = Jsonc.parse("﻿{\r\n \"m\": \"🚨 hi\",\r\n \"l\": [1,2,],\r\n}");
        assertEquals("🚨 hi", c.get(List.of("m")));
        assertEquals(new ArrayList<>(List.of(1, 2)), c.get(List.of("l")));
    }

    @Test
    void errorGivesLineOnlyNoSnippet() {
        String text = "{\n  \"a\": 1,\n  \"url\": \"https://secret\n}";
        JsoncException e = assertThrows(JsoncException.class, () -> Jsonc.parse(text));
        assertEquals("line 3", e.getMessage());
        assertFalse(e.getMessage().contains("secret"));
    }

    @Test
    void otherSyntaxErrorsReportTheirLine() {
        assertEquals("line 2", assertThrows(JsoncException.class, () -> Jsonc.parse("{\n\"a\" 1}")).getMessage());
        assertEquals("line 1", assertThrows(JsoncException.class, () -> Jsonc.parse("{\"a\":1} x")).getMessage());
        assertEquals("line 1", assertThrows(JsoncException.class, () -> Jsonc.parse("")).getMessage());
    }

    @Test
    void writeThenParseRoundTrips() throws Exception {
        CommentedConfig c = CommentedConfig.of(java.util.LinkedHashMap::new, com.electronwill.nightconfig.core.InMemoryCommentedFormat.defaultInstance());
        c.set(List.of("_configVersion"), 1);
        c.setComment(List.of("_configVersion"), "DO NOT MODIFY");
        c.set(List.of("name"), "line\n\"quoted\" \\ 🚨 café");
        c.setComment(List.of("name"), "the name\nsecond line");
        c.set(List.of("big"), 3000000000L);
        c.set(List.of("ratio"), 2.5);
        c.set(List.of("on"), true);
        c.set(List.of("list"), new ArrayList<>(List.of("a", 2)));
        c.set(List.of("empty"), new ArrayList<>());
        CommentedConfig inner = CommentedConfig.inMemory();
        inner.set(List.of("x.y"), "v");
        inner.setComment(List.of("x.y"), "inner comment");
        c.set(List.of("obj"), inner);
        c.setComment(List.of("obj"), "an object");

        String text = Jsonc.write(c, "Header text\nmore");
        assertFalse(text.contains("\r"));
        assertTrue(text.contains("🚨"));
        CommentedConfig back = Jsonc.parse(text);

        assertEquals((Object) c.get(List.of("name")), (Object) back.get(List.of("name")));
        assertEquals((Object) c.get(List.of("big")), (Object) back.get(List.of("big")));
        assertEquals((Object) c.get(List.of("ratio")), (Object) back.get(List.of("ratio")));
        assertEquals((Object) c.get(List.of("list")), (Object) back.get(List.of("list")));
        assertEquals((Object) c.get(List.of("empty")), (Object) back.get(List.of("empty")));
        assertEquals("v", back.get(List.of("obj", "x.y")));
        assertEquals("the name\nsecond line", back.getComment(List.of("name")));
        assertEquals("an object", back.getComment(List.of("obj")));
        assertEquals("inner comment", back.getComment(List.of("obj", "x.y")));
        assertEquals("DO NOT MODIFY", back.getComment(List.of("_configVersion")));
        // the header block must not leak into the first key after it, even over repeated rewrites
        assertEquals("the name\nsecond line", back.getComment(List.of("name")));
        CommentedConfig again = Jsonc.parse(Jsonc.write(back, "Header text\nmore"));
        assertEquals("the name\nsecond line", again.getComment(List.of("name")));
    }

    @Test
    void headerDoesNotLeakIntoFirstKeyWithoutComment() throws Exception {
        CommentedConfig c = CommentedConfig.of(java.util.LinkedHashMap::new, com.electronwill.nightconfig.core.InMemoryCommentedFormat.defaultInstance());
        c.set(List.of("_configVersion"), 1);
        c.set(List.of("first"), 1);
        CommentedConfig back = Jsonc.parse(Jsonc.write(c, "Header text"));
        assertEquals(null, back.getComment(List.of("first")));
    }

    @Test
    void writePutsVersionThenHeader() {
        CommentedConfig c = CommentedConfig.inMemory();
        c.set(List.of("other"), 5);
        c.set(List.of("_configVersion"), 1);
        c.setComment(List.of("_configVersion"), "DO NOT MODIFY: x");
        String text = Jsonc.write(c, "About this file");
        String[] lines = text.split("\n");
        assertEquals("{", lines[0]);
        assertEquals("  // DO NOT MODIFY: x", lines[1]);
        assertEquals("  \"_configVersion\": 1,", lines[2]);
        assertTrue(lines[3].trim().startsWith("/*"));
        assertTrue(text.indexOf("\"other\"") > text.indexOf("*/"));
        assertTrue(text.endsWith("}\n"));
    }

    @Test
    void writeWithoutVersionStartsWithHeaderAndEmptyHeaderIsOmitted() {
        CommentedConfig c = CommentedConfig.inMemory();
        c.set(List.of("a"), 1);
        assertTrue(Jsonc.write(c, "H").startsWith("{\n  /*"));
        assertFalse(Jsonc.write(c, "").contains("/*"));
    }

    @Test
    void shortObjectsInAListTakeOneLineEach() throws JsoncException {
        String box = "{ \"name\": \"A\", \"value\": \"b\", \"inline\": true }";
        CommentedConfig c = Jsonc.parse("{\"l\": [" + box + ", " + box + ", {\"deep\": [1]}, {}]}");
        assertEquals("{\n  \"l\": [\n    " + box + ",\n    " + box + ",\n    {\n      \"deep\": [1]\n    },\n    {}\n  ]\n}\n",
                Jsonc.write(c, null));
    }

    @Test
    void aLongListOfTextsTakesOneLineEach() throws JsoncException {
        String a = "\"" + "a".repeat(60) + "\"";
        assertEquals("{\n  \"l\": [\n    " + a + ",\n    " + a + "\n  ],\n  \"s\": [\"x\", \"y\"]\n}\n",
                Jsonc.write(Jsonc.parse("{\"l\": [" + a + ", " + a + "], \"s\": [\"x\", \"y\"]}"), null));
    }
}
