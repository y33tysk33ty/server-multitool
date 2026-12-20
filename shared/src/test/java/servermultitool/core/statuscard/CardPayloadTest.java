package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class CardPayloadTest {
    static final Instant NOW = CardValuesTest.NOW;

    static JsonObject root(CardLook filled) {
        return JsonParser.parseString(CardPayload.json(filled, NOW).orElseThrow()).getAsJsonObject();
    }

    static JsonObject embed(CardLook filled) {
        return root(filled).getAsJsonArray("embeds").get(0).getAsJsonObject();
    }

    static CardLook look(String message, String title, List<String> lines, List<CardBox> boxes, String footer) {
        return new CardLook(message, title, "", OptionalInt.empty(), lines, boxes, "", "", footer, "", false);
    }

    static List<String> fields(JsonObject embed) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : embed.getAsJsonArray("fields")) {
            JsonObject f = e.getAsJsonObject();
            out.add(f.get("name").getAsString() + "=" + f.get("value").getAsString() + "=" + f.get("inline").getAsBoolean());
        }
        return out;
    }

    @Test
    void defaultCardEqualsTheOldModsCard() {
        JsonObject e = embed(CardTemplate.fill(CardLook.ONLINE,
                CardValues.online(CardValuesTest.facts(), CardValuesTest.stats(), NOW, 20)));
        assertEquals("My Server", e.get("title").getAsString());
        assertEquals(3066993, e.get("color").getAsInt());
        assertEquals(List.of("Status=🟢 Online=true", "Players Online=3/20=true", "Server Uptime=2 h 5 min=true",
                "Server Version=NeoForge 21.1.268 · Minecraft 1.21.1=true", "TPS / MSPT=20 TPS · 5.2 ms=true",
                "Today=12 chat messages · 1 player · peak 3 online=false", "Address=`play.example.com`=false"), fields(e));
        assertEquals("Updated", e.getAsJsonObject("footer").get("text").getAsString());
        assertEquals(NOW, Instant.parse(e.get("timestamp").getAsString()));
        assertFalse(e.has("description"));
    }

    @Test
    void offlineCardEqualsTheOldModsCard() {
        JsonObject e = embed(CardTemplate.fill(CardLook.OFFLINE,
                CardValues.offline(CardValuesTest.facts(), CardValuesTest.stats(), NOW)));
        assertEquals(15158332, e.get("color").getAsInt());
        assertEquals(List.of("Status=🔴 Offline=true", "Today=12 chat messages · 1 player · peak 3 online=false",
                "Address=`play.example.com`=false"), fields(e));
    }

    @Test
    void nothingCanPing() {
        JsonObject r = root(look("@everyone <@1> <@&2>", "T", List.of(), List.of(), ""));
        assertEquals("{\"parse\":[]}", r.get("allowed_mentions").toString());
        assertEquals("@everyone <@1> <@&2>", r.get("content").getAsString());
    }

    @Test
    void linesAndBoxesTogether() {
        JsonObject e = embed(look("", "", List.of("one", "", "two"), List.of(new CardBox("", "v", false)), ""));
        assertEquals("one\n\ntwo", e.get("description").getAsString());
        assertEquals(List.of("\u200B=v=false"), fields(e));
    }

    @Test
    void limitsAreKept() {
        String big = "x".repeat(5000);
        List<CardBox> boxes = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            boxes.add(new CardBox(i == 0 ? big : "n", i == 0 ? big : "v", false));
        }
        JsonObject r = root(look(big, big, List.of(), boxes, big));
        assertEquals(2000, r.get("content").getAsString().length());
        JsonObject e = r.getAsJsonArray("embeds").get(0).getAsJsonObject();
        assertEquals(256, e.get("title").getAsString().length());
        assertEquals(2048, e.getAsJsonObject("footer").get("text").getAsString().length());
        JsonArray f = e.getAsJsonArray("fields");
        assertEquals(25, f.size());
        assertEquals(256, f.get(0).getAsJsonObject().get("name").getAsString().length());
        assertEquals(1024, f.get(0).getAsJsonObject().get("value").getAsString().length());
    }

    @Test
    void wholeCardStaysUnder6000() {
        String big = "x".repeat(5000);
        List<CardBox> boxes = List.of(new CardBox("a", big, false), new CardBox("b", big, false));
        JsonObject e = embed(look("", "Title", List.of(big), boxes, "foot"));
        assertEquals(4096, e.get("description").getAsString().length());
        assertEquals(1, e.getAsJsonArray("fields").size(), "boxes go from the end first");
        assertTrue(total(e) <= 6000, "" + total(e));
        JsonObject noBoxes = embed(look("", big, List.of(big), boxes, big));
        assertFalse(noBoxes.has("fields"));
        assertEquals(6000, total(noBoxes), "then the lines are cut");
    }

    static int total(JsonObject e) {
        int n = 0;
        for (String k : List.of("title", "description")) {
            n += e.has(k) ? e.get(k).getAsString().length() : 0;
        }
        n += e.has("footer") ? e.getAsJsonObject("footer").get("text").getAsString().length() : 0;
        if (e.has("fields")) {
            for (JsonElement f : e.getAsJsonArray("fields")) {
                n += f.getAsJsonObject().get("name").getAsString().length() + f.getAsJsonObject().get("value").getAsString().length();
            }
        }
        return n;
    }

    @Test
    void emptyPartsAreNotSent() {
        assertEquals("{\"title\":\"T\"}", embed(look("", "T", List.of(), List.of(), "")).toString());
    }

    @Test
    void everyPartIsSent() {
        JsonObject e = embed(new CardLook("", "T", "https://t", OptionalInt.of(7), List.of(), List.of(), "https://s.png",
                "https://b.png", "F", "https://i.png", true));
        assertEquals("https://t", e.get("url").getAsString());
        assertEquals("https://s.png", e.getAsJsonObject("thumbnail").get("url").getAsString());
        assertEquals("https://b.png", e.getAsJsonObject("image").get("url").getAsString());
        assertEquals("https://i.png", e.getAsJsonObject("footer").get("icon_url").getAsString());
        assertEquals(7, e.get("color").getAsInt());
    }

    @Test
    void clearedPartsAreSentAsEmpty() {
        assertEquals("", root(look("", "T", List.of(), List.of(), "")).get("content").getAsString());
        assertEquals(0, root(look("only text", "", List.of(), List.of(), "")).getAsJsonArray("embeds").size());
    }

    @Test
    void nothingToShowGivesNoCard() {
        assertEquals(Optional.empty(), CardPayload.json(look("", "", List.of(), List.of(), ""), NOW));
        assertEquals(Optional.empty(), CardPayload.json(look(" ", " ", List.of("", " "), List.of(), ""), NOW));
    }

    @Test
    void noUserNameIsSent() {
        JsonObject r = root(CardLook.ONLINE);
        assertFalse(r.has("username"));
        assertFalse(r.has("avatar_url"));
    }
}
