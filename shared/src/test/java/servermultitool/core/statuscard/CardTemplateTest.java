package servermultitool.core.statuscard;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CardTemplateTest {
    static final Map<String, String> ONLINE = Map.of("online_players", "0/10", "tps", "20", "mspt", "5.2 ms",
            "server", "My Server", "uptime", "2 h 5 min", "address", "");
    static final Map<String, String> OFFLINE = with("uptime", "");

    static Map<String, String> with(String name, String value) {
        Map<String, String> m = new HashMap<>(ONLINE);
        m.put(name, value);
        return m;
    }

    static CardLook lines(String... lines) {
        return new CardLook("", "", "", OptionalInt.empty(), List.of(lines), List.of(), "", "", "", "", false);
    }

    static CardLook boxes(CardBox... boxes) {
        return new CardLook("", "", "", OptionalInt.empty(), List.of(), List.of(boxes), "", "", "", "", false);
    }

    @Test
    void ownersExample() {
        assertEquals(List.of("Online Players: 0/10", "TPS: 20   MSPT: 5.2 ms"),
                CardTemplate.fill(lines("Online Players: {online_Players}", "TPS: {TPS}   MSPT: {MSPT}"), ONLINE).lines());
    }

    @Test
    void unknownPlaceholderStaysAsTyped() {
        CardLook l = lines("{tsp} {TPS} {not one} {}");
        assertEquals(List.of("{tsp} 20 {not one} {}"), CardTemplate.fill(l, ONLINE).lines());
        assertEquals(Set.of("tsp"), CardTemplate.unknown(l));
    }

    @Test
    void lineWithOnlyEmptyPlaceholdersIsLeftOut() {
        assertEquals(List.of(" My Server", "", "plain"),
                CardTemplate.fill(lines("Up: {uptime}", "{uptime} {server}", "", "plain"), OFFLINE).lines());
    }

    @Test
    void boxIsJudgedByItsValue() {
        assertEquals(List.of(new CardBox("My Server", "x", true)), CardTemplate.fill(boxes(
                new CardBox("Address", "`{address}`", false), new CardBox("Typed", "", false),
                new CardBox("{server}", "x", true)), ONLINE).boxes());
    }

    @Test
    void otherPartsAreFilledToo() {
        CardLook l = CardTemplate.fill(new CardLook("Up {uptime}", "{server}", "https://example.com",
                OptionalInt.of(5), List.of(), List.of(), "https://a/b.png", "", "Address {address}", "", true), ONLINE);
        assertEquals(new CardLook("Up 2 h 5 min", "My Server", "https://example.com", OptionalInt.of(5), List.of(),
                List.of(), "https://a/b.png", "", "", "", true), l);
    }

    @Test
    void valuesAreNotScannedAgain() {
        assertEquals(List.of("{tps} $1 \\"), CardTemplate.fill(lines("{server}"), with("server", "{tps} $1 \\")).lines());
    }
}
