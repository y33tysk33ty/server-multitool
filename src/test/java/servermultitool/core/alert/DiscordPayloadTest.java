package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class DiscordPayloadTest {
    private final Texts texts = Texts.loadDefault();

    private Alert alert(Severity sev, String title, String body, Optional<Location> loc,
                        List<SuggestedFix> fixes, Optional<String> report) {
        return new Alert("lag", sev, title, body, loc, fixes, report, "k");
    }

    private JsonObject embed(Alert a) {
        JsonObject root = JsonParser.parseString(DiscordPayload.build(a, texts)).getAsJsonObject();
        return root.getAsJsonArray("embeds").get(0).getAsJsonObject();
    }

    @Test
    void containsTitleBodyFixesAndLocation() {
        Alert a = alert(Severity.WARNING, "Lag", "Too many items",
                Optional.of(new Location("minecraft:overworld", 1, 64, 2)),
                List.of(new SuggestedFix("clear the items")), Optional.of("r1.txt"));
        JsonObject root = JsonParser.parseString(DiscordPayload.build(a, texts)).getAsJsonObject();
        assertEquals("Server MultiTool", root.get("username").getAsString());
        JsonObject e = root.getAsJsonArray("embeds").get(0).getAsJsonObject();
        assertEquals("Lag", e.get("title").getAsString());
        assertEquals("Too many items\n\n" + texts.get("alert.fix", "clear the items"),
                e.get("description").getAsString());
        JsonArray fields = e.getAsJsonArray("fields");
        assertEquals(1, fields.size());
        assertEquals("Location", fields.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals("Overworld 1/64/2", fields.get(0).getAsJsonObject().get("value").getAsString());
        assertEquals(texts.get("alert.report", "r1.txt"),
                e.getAsJsonObject("footer").get("text").getAsString());
    }

    @Test
    void footerFallsBackToModule() {
        JsonObject e = embed(alert(Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty()));
        assertEquals("Server MultiTool · lag", e.getAsJsonObject("footer").get("text").getAsString());
        assertEquals("b", e.get("description").getAsString());
        assertEquals(0, e.getAsJsonArray("fields").size());
    }

    @Test
    void noMentionsAllowed() {
        JsonObject root = JsonParser.parseString(DiscordPayload.build(
                alert(Severity.INFO, "t", "@everyone", Optional.empty(), List.of(), Optional.empty()), texts))
                .getAsJsonObject();
        assertEquals(0, root.getAsJsonObject("allowed_mentions").getAsJsonArray("parse").size());
    }

    @Test
    void severityColours() {
        assertEquals(0x3498DB, colour(Severity.INFO));
        assertEquals(0xF1C40F, colour(Severity.WARNING));
        assertEquals(0xE74C3C, colour(Severity.CRITICAL));
    }

    private int colour(Severity s) {
        return embed(alert(s, "t", "b", Optional.empty(), List.of(), Optional.empty())).get("color").getAsInt();
    }

    @Test
    void truncatesLongText() {
        JsonObject e = embed(alert(Severity.INFO, "t".repeat(300), "b".repeat(5000),
                Optional.empty(), List.of(), Optional.empty()));
        String title = e.get("title").getAsString();
        String desc = e.get("description").getAsString();
        assertEquals(256, title.length());
        assertTrue(title.endsWith("…"));
        assertEquals(4096, desc.length());
        assertTrue(desc.endsWith("…"));
    }

    @Test
    void cuttingNeverSplitsAnEmoji() {
        // 254 letters then an emoji (two UTF-16 units) that would be cut in half at 255
        String cut = DiscordPayload.truncate("a".repeat(254) + "\uD83D\uDE00" + "b".repeat(10), 256);
        assertTrue(cut.endsWith("…"));
        assertTrue(cut.length() <= 256);
        assertTrue(!Character.isHighSurrogate(cut.charAt(cut.length() - 2)), "half an emoji left");
    }

    @Test
    void neverContainsSlash() {
        JsonObject e = embed(alert(Severity.INFO, "t", "b", Optional.empty(),
                List.of(new SuggestedFix("clear the 400 dropped items")), Optional.empty()));
        assertTrue(e.get("description").getAsString().contains("clear the 400 dropped items"));
        assertTrue(!e.get("description").getAsString().contains("/"));
    }

    @Test
    void allowedMentionsListsExactIds() {
        Alert a = alert(Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty());
        DiscordTemplate.Rendered r = new DiscordTemplate.Rendered("<@1> <@&2> @everyone", "t", "b",
                List.of("1"), List.of("2"), true);
        JsonObject root = JsonParser.parseString(DiscordPayload.build(a, r, texts)).getAsJsonObject();
        assertEquals("<@1> <@&2> @everyone", root.get("content").getAsString());
        JsonObject m = root.getAsJsonObject("allowed_mentions");
        assertEquals("everyone", m.getAsJsonArray("parse").get(0).getAsString());
        assertEquals("1", m.getAsJsonArray("users").get(0).getAsString());
        assertEquals("2", m.getAsJsonArray("roles").get(0).getAsString());
        JsonObject none = JsonParser.parseString(DiscordPayload.build(a,
                new DiscordTemplate.Rendered("", "t", "b", List.of(), List.of(), false), texts)).getAsJsonObject();
        assertTrue(!none.has("content"));
    }

    @Test
    void fixCommandNeverAppearsInDiscordPayload() {
        Alert a = alert(Severity.WARNING, "Lag", "b", Optional.empty(),
                List.of(new SuggestedFix("clear items", Optional.of("/smt lag fix SECRETTOKEN"))), Optional.empty());
        String json = DiscordPayload.build(a, texts);
        assertTrue(json.contains("clear items"));
        assertTrue(!json.contains("SECRETTOKEN") && !json.contains("/smt lag fix"));
    }
}
