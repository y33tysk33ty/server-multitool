package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.config.SettingsLoader;
import servermultitool.core.config.SmtSettings;

class CardSettingsTest {
    static final String LINK = "https://discord.com/api/webhooks/123/SecretToken-x";
    @TempDir
    Path dir;
    final List<String> warnings = new ArrayList<>();

    Path file() {
        return dir.resolve("status-card.json");
    }

    SmtSettings loadAll() {
        return SettingsLoader.tryLoad(dir, Map.of("status_card", new CardSettingsParser()), Optional.empty(),
                warnings::add).settings();
    }

    CardSettings load() {
        return loadAll().moduleSettings("status_card", CardSettings.class);
    }

    CardSettings load(String json) throws IOException {
        Files.writeString(file(), json);
        return load();
    }

    @Test
    void newFileHoldsTheWholeDefaultLook() throws IOException {
        CardSettings s = load();
        assertEquals(CardSettings.DEFAULTS, s);
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(Optional.empty(), s.webhook());
        assertEquals(60, s.refreshSeconds());
        assertEquals(20, s.maxPlayerNames());
        assertEquals(List.of("Status", "Players Online", "Server Uptime", "Server Version", "TPS / MSPT", "Today",
                "Address"), s.online().boxes().stream().map(CardBox::name).toList());
        assertEquals(List.of(true, true, true, true, true, false, false),
                s.online().boxes().stream().map(CardBox::inline).toList());
        assertEquals(List.of("Status", "Today", "Address"), s.offline().boxes().stream().map(CardBox::name).toList());

        String text = Files.readString(file());
        for (String name : CardValues.NAMES) {
            assertTrue(text.contains("{" + name + "}"), name + " is not explained in " + text);
        }
        assertTrue(text.contains("{ \"name\": \"Players Online\", \"value\": \"{online_players}\", \"inline\": true },\n"),
                "one box per line: " + text);
        assertEquals(s, load(), "reading the written file gives the same");
        assertEquals(text, Files.readString(file()), "and does not change it again");
    }

    @Test
    void toolIsOffInANewConfig() {
        assertFalse(loadAll().moduleEnabled().get("status_card"));
    }

    @Test
    void ownSettingsAreRead() throws IOException {
        CardSettings s = load("""
                { "webhook": "%s?thread_id=5", "address": "play.example.com", "refreshSeconds": 30,
                  "timeZone": "America/New_York", "maxPlayerNames": 5,
                  "online": { "message": "Hello", "titleLink": "https://example.com", "color": "#ff8800",
                    "lines": ["Online Players: {online_Players}", "TPS: {TPS}"], "boxes": [],
                    "smallPicture": "https://example.com/a.png", "footer": "", "showTime": false } }
                """.formatted(LINK));
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals("123", WebhookLink.id(s.webhook().orElseThrow()));
        assertEquals(ZoneId.of("America/New_York"), s.timeZone());
        CardLook on = s.online();
        assertEquals("Hello", on.message());
        assertEquals("{server}", on.title());
        assertEquals("https://example.com", on.titleLink());
        assertEquals(OptionalInt.of(0xFF8800), on.color());
        assertEquals(List.of("Online Players: {online_Players}", "TPS: {TPS}"), on.lines());
        assertEquals(List.of(), on.boxes());
        assertEquals("https://example.com/a.png", on.smallPicture());
        assertEquals("", on.footer());
        assertFalse(on.showTime());
        assertEquals(CardLook.OFFLINE, s.offline());
    }

    @Test
    void deletedBoxesStayDeleted() throws IOException {
        String one = "{ \"online\": { \"boxes\": [ { \"name\": \"A\", \"value\": \"b\" } ] }, \"offline\": { \"boxes\": [] } }";
        assertEquals(List.of(new CardBox("A", "b", false)), load(one).online().boxes());
        CardSettings again = load(); // the first load filled in the missing keys and saved
        assertEquals(List.of(new CardBox("A", "b", false)), again.online().boxes());
        assertEquals(List.of(), again.offline().boxes());
    }

    @Test
    void badColourAndPictureAreSkippedWithOneWarningEach() throws IOException {
        CardSettings s = load("{ \"online\": { \"color\": \"red\", \"bigPicture\": \"pic.png\" } }");
        assertEquals(OptionalInt.empty(), s.online().color());
        assertEquals("", s.online().bigPicture());
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("online.color"), warnings.get(0));
        assertTrue(warnings.get(1).contains("online.bigPicture"), warnings.get(1));
    }

    @Test
    void emptyColourMeansNoStripe() throws IOException {
        assertEquals(OptionalInt.empty(), load("{ \"online\": { \"color\": \"\" } }").online().color());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void badWebhookNeverShowsItsValue() throws IOException {
        for (String bad : List.of("\"discord.com/api/webhooks/1/SecretToken\"", "\"http://x/SecretToken\"",
                "\"https://discord.com/api/webhooks/abc/SecretToken\"", "\"https://discord.com/api/webhooks/123\"",
                "\"https://x y/webhooks/1/SecretToken\"", "[\"SecretToken\"]")) {
            warnings.clear();
            assertEquals(Optional.empty(), load("{ \"webhook\": " + bad + " }").webhook(), bad);
            assertEquals(1, warnings.size(), warnings.toString());
            assertFalse(warnings.get(0).contains("SecretToken"), warnings.get(0));
            assertTrue(warnings.get(0).contains("webhook"), warnings.get(0));
        }
    }

    @Test
    void alertWebhookNameIsNotAccepted() throws IOException {
        assertEquals(Optional.empty(), load("{ \"webhook\": \"staff\" }").webhook());
        assertTrue(warnings.get(0).contains("link"), warnings.get(0));
    }

    @Test
    void toStringHidesTheLink() throws IOException {
        CardSettings s = load("{ \"webhook\": \"" + LINK + "\" }");
        assertTrue(s.webhook().isPresent());
        assertFalse(s.toString().contains("SecretToken"), s.toString());
        assertFalse(loadAll().toString().contains("SecretToken"));
    }

    @Test
    void boxOfTheWrongShapeIsSkipped() throws IOException {
        CardSettings s = load("{ \"online\": { \"boxes\": [ {\"name\": \"A\", \"value\": \"a\"}, {\"name\": \"B\"},"
                + " 7, {\"value\": \"no name\", \"inline\": true}, {\"name\": \"D\", \"value\": \"d\", \"inline\": \"yes\"} ] } }");
        assertEquals(List.of(new CardBox("A", "a", false), new CardBox("", "no name", true),
                new CardBox("D", "d", false)), s.online().boxes());
        assertEquals(3, warnings.size(), warnings.toString());
        assertTrue(String.join("\n", warnings).contains("boxes entry 2"), warnings.toString());
        assertTrue(String.join("\n", warnings).contains("boxes entry 3"), warnings.toString());
        assertTrue(String.join("\n", warnings).contains("boxes entry 5"), warnings.toString());
    }

    @Test
    void moreThan25BoxesWarns() throws IOException {
        StringBuilder boxes = new StringBuilder("{\"name\": \"0\", \"value\": \"0\"}");
        for (int i = 1; i < 27; i++) {
            boxes.append(", {\"name\": \"").append(i).append("\", \"value\": \"x\"}");
        }
        assertEquals(25, load("{ \"online\": { \"boxes\": [" + boxes + "] } }").online().boxes().size());
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void refreshBelow30UsesTheDefault() throws IOException {
        assertEquals(60, load("{ \"refreshSeconds\": 5 }").refreshSeconds());
        assertEquals(1, warnings.size(), warnings.toString());
    }

    @Test
    void unknownTimeZoneWarnsAndUsesTheMachines() throws IOException {
        assertEquals(ZoneId.systemDefault(), load("{ \"timeZone\": \"Mars/Base\" }").timeZone());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("timeZone"), warnings.get(0));
    }

    @Test
    void unknownPlaceholderWarnsOnceWithItsName() throws IOException {
        load("{ \"online\": { \"lines\": [\"{tsp} {TPS}\"], \"boxes\": [ {\"name\": \"A\", \"value\": \"{tsp}\"} ] } }");
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("{tsp}"), warnings.get(0));
    }
}
