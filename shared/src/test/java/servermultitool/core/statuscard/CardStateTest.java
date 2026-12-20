package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CardStateTest {
    static final LocalDate DAY = LocalDate.of(2026, 12, 5);
    @TempDir Path dir;

    @Test
    void unknownOrDamagedFileGivesAFreshState() throws Exception {
        Path damaged = dir.resolve("state.json");
        Files.writeString(damaged, "{ not json");
        for (Path f : new Path[] {dir.resolve("none.json"), damaged}) {
            CardState s = CardState.load(f, DAY);
            assertNull(s.messageId);
            assertNull(s.webhookId);
            assertEquals(DAY, s.stats.day());
            assertEquals(0, s.stats.chatMessages());
        }
    }

    @Test
    void oldModFileLoadsWithoutAWebhook() throws Exception {
        Path f = dir.resolve("state.json");
        UUID a = UUID.randomUUID();
        Files.writeString(f, "{\"messageId\":\"77\",\"day\":\"2026-12-05\",\"chatMessages\":12,\"peakOnline\":3,"
                + "\"players\":[\"" + a + "\"]}");
        CardState s = CardState.load(f, DAY.plusDays(3));
        assertEquals("77", s.messageId);
        assertNull(s.webhookId);
        assertEquals(DAY, s.stats.day(), "load keeps the saved day; the card rolls it");
        assertEquals(12, s.stats.chatMessages());
        assertEquals(3, s.stats.peakOnline());
        s.stats.joined(a, 1);
        assertEquals(1, s.stats.players());
    }

    @Test
    void numbersAloneAreEnough() throws Exception {
        // what is left when only the day's numbers are carried over from the old mod
        Path f = dir.resolve("state.json");
        Files.writeString(f, "{\"day\":\"2026-12-05\",\"chatMessages\":12,\"peakOnline\":3,\"players\":[]}");
        CardState s = CardState.load(f, DAY);
        assertNull(s.messageId);
        assertEquals(12, s.stats.chatMessages());
    }

    @Test
    void roundTripKeepsEverything() throws Exception {
        Path f = dir.resolve("deeper").resolve("state.json");
        CardState s = CardState.load(f, DAY);
        s.messageId = "999";
        s.webhookId = "123";
        s.stats.chat();
        s.stats.joined(UUID.randomUUID(), 1);
        CardState.write(f, s.toJson());
        CardState.write(f, s.toJson());
        CardState back = CardState.load(f, DAY);
        assertEquals("999", back.messageId);
        assertEquals("123", back.webhookId);
        assertEquals(1, back.stats.chatMessages());
        assertEquals(1, back.stats.players());
        assertEquals(1, back.stats.peakOnline());
    }

    @Test
    void savedStateHoldsNoLink() {
        CardState s = CardState.load(dir.resolve("none.json"), DAY);
        s.webhookId = "123";
        assertTrue(s.toJson().contains("\"webhookId\":\"123\""));
        assertFalse(s.toJson().contains("http"));
    }
}
