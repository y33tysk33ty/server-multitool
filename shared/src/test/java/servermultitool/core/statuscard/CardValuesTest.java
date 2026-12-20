package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CardValuesTest {
    static final Instant NOW = Instant.ofEpochSecond(1_700_007_500);
    static final Instant STARTED = Instant.ofEpochSecond(1_700_000_000); // 2 h 5 min earlier

    /** 3 of 20 players online, 5.24 ms per tick. */
    static CardFacts facts() {
        return facts(List.of("steve", "Alex", "_Under_Score_"), 5.24, 20);
    }

    static CardFacts facts(List<String> names, double mspt, double rate) {
        return new CardFacts("My Server", "play.example.com", "§aHi §lthere", 3, 20, names, STARTED, mspt, rate,
                "NeoForge 21.1.268", "1.21.1", 214, (long) (4.1 * (1L << 30)), 10L << 30, 152, "Rain");
    }

    static DayStats stats() {
        DayStats s = new DayStats(LocalDate.of(2026, 12, 5));
        for (int i = 0; i < 12; i++) {
            s.chat();
        }
        s.joined(UUID.randomUUID(), 3);
        return s;
    }

    @Test
    void everyNameHasAValueOnlineAndOffline() {
        Set<String> names = Set.copyOf(CardValues.NAMES);
        assertEquals(names, CardValues.online(facts(), stats(), NOW, 20).keySet());
        assertEquals(names, CardValues.offline(facts(), stats(), NOW).keySet());
    }

    @Test
    void onlineValuesMatchTheOldCard() {
        Map<String, String> v = CardValues.online(facts(), stats(), NOW, 20);
        assertEquals("My Server", v.get("server"));
        assertEquals("play.example.com", v.get("address"));
        assertEquals("3/20", v.get("online_players"));
        assertEquals("3", v.get("player_count"));
        assertEquals("20", v.get("max_players"));
        assertEquals("2 h 5 min", v.get("uptime"));
        assertEquals("NeoForge 21.1.268", v.get("loader"));
        assertEquals("1.21.1", v.get("minecraft"));
        assertEquals("20", v.get("tps"));
        assertEquals("5.2 ms", v.get("mspt"));
        assertEquals("214", v.get("mods"));
        assertEquals("152", v.get("world_day"));
        assertEquals("Rain", v.get("weather"));
        assertEquals("12 chat messages", v.get("chat_today"));
        assertEquals("12", v.get("chat_today_number"));
        assertEquals("1 player", v.get("players_today"));
        assertEquals("1", v.get("players_today_number"));
        assertEquals("3", v.get("peak_today"));
    }

    @Test
    void uptimeInWords() {
        assertEquals("under a minute", uptime(59));
        assertEquals("5 min", uptime(300));
        assertEquals("2 h 0 min", uptime(7200));
        assertEquals("3 d 0 h 42 min", uptime(3 * 86400 + 42 * 60));
    }

    static String uptime(long seconds) {
        return CardValues.online(facts(), stats(), STARTED.plusSeconds(seconds), 20).get("uptime");
    }

    @Test
    void slowServerShowsRealTps() {
        assertEquals("10.0", CardValues.online(facts(List.of(), 100, 20), stats(), NOW, 20).get("tps"));
        assertEquals("40", CardValues.online(facts(List.of(), 10, 40), stats(), NOW, 20).get("tps"));
        assertEquals("33.3", CardValues.online(facts(List.of(), 30, 40), stats(), NOW, 20).get("tps"));
    }

    @Test
    void offlineLeavesLiveNumbersEmpty() {
        Map<String, String> v = CardValues.offline(facts(), stats(), NOW);
        for (String name : List.of("online_players", "player_count", "max_players", "player_names", "uptime", "started",
                "tps", "mspt", "memory_used", "memory_max", "world_day", "weather")) {
            assertEquals("", v.get(name), name);
        }
        assertEquals("12 chat messages", v.get("chat_today"));
        assertEquals("NeoForge 21.1.268", v.get("loader"));
        assertEquals("Hi there", v.get("motd"));
    }

    @Test
    void startedAndStoppedAreDiscordTimes() {
        Map<String, String> on = CardValues.online(facts(), stats(), NOW, 20);
        assertEquals("<t:1700000000:R>", on.get("started"));
        assertEquals("", on.get("stopped"));
        assertEquals("<t:1700007500:R>", CardValues.offline(facts(), stats(), NOW).get("stopped"));
    }

    @Test
    void longNameListIsCut() {
        List<String> six = List.of("Steve", "Zed", "Alex", "Yan", "Una", "Vic");
        assertEquals("Alex, Steve, +4 more",
                CardValues.online(facts(six, 5, 20), stats(), NOW, 2).get("player_names"));
        assertEquals("", CardValues.online(facts(List.of(), 5, 20), stats(), NOW, 2).get("player_names"));
    }

    @Test
    void nameSymbolsAreEscaped() {
        String names = CardValues.online(facts(), stats(), NOW, 20).get("player_names");
        assertTrue(names.contains("\\_Under\\_Score\\_"), names);
    }

    @Test
    void motdLosesColourCodes() {
        assertEquals("Hi there", CardValues.online(facts(), stats(), NOW, 20).get("motd"));
    }

    @Test
    void memoryInGigabytes() {
        Map<String, String> v = CardValues.online(facts(), stats(), NOW, 20);
        assertEquals("4.1 GB", v.get("memory_used"));
        assertEquals("10 GB", v.get("memory_max"));
    }
}
