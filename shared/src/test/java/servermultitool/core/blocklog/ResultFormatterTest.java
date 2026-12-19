package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class ResultFormatterTest {
    private static final long NOW = 100_000_000L;
    private static final Texts T = Texts.loadDefault();
    private static final Actor STEVE = Actor.player(UUID.fromString("11111111-2222-3333-4444-555555555555"), "Steve");
    private static final Actor ALEX = Actor.player(UUID.fromString("22222222-2222-3333-4444-555555555555"), "Alex");

    private static BlockLogRecord rec(long agoMillis, Actor a, Action act, String target, int amount, String detail) {
        return new BlockLogRecord(NOW - agoMillis, "minecraft:overworld", 120, 64, -30, a, act, target, amount, detail);
    }

    private static String one(BlockLogRecord r) {
        List<String> lines = ResultFormatter.lines(List.of(r), NOW, T);
        assertEquals(1, lines.size());
        return lines.get(0);
    }

    @Test
    void place() {
        assertEquals("2h ago  Steve placed minecraft:stone  (120, 64, -30)",
                one(rec(2 * 3_600_000L, STEVE, Action.PLACE, "minecraft:stone", 1, "")));
    }

    @Test
    void breakLine() {
        assertEquals("2h ago  Steve broke minecraft:chest  (120, 64, -30)",
                one(rec(2 * 3_600_000L, STEVE, Action.BREAK, "minecraft:chest", 1, "")));
    }

    @Test
    void explosionGroupsABlast() {
        Actor creeper = Actor.creeperTargeting(STEVE_ID(), "Steve");
        java.util.ArrayList<BlockLogRecord> list = new java.util.ArrayList<>();
        for (int i = 0; i < 14; i++) {
            list.add(rec(86_400_000L, creeper, Action.EXPLOSION, "minecraft:dirt", 1, ""));
        }
        List<String> lines = ResultFormatter.lines(list, NOW, T);
        assertEquals(List.of("1d ago  creeper (targeting Steve) blew up 14 blocks  near (120, 64, -30)"), lines);
    }

    @Test
    void creeperTargetingSteveAndStevesTntInTheSameSecondStaySeparate() {
        Actor creeper = Actor.creeperTargeting(STEVE_ID(), "Steve");
        List<BlockLogRecord> list = List.of(
                rec(60_000L, creeper, Action.EXPLOSION, "minecraft:dirt", 1, ""),
                rec(60_000L, creeper, Action.EXPLOSION, "minecraft:dirt", 1, ""),
                rec(60_000L, STEVE, Action.EXPLOSION, "minecraft:dirt", 1, ""));
        List<String> lines = ResultFormatter.lines(list, NOW, T);
        assertEquals(List.of(
                "1m ago  creeper (targeting Steve) blew up 2 blocks  near (120, 64, -30)",
                "1m ago  Steve blew up 1 block  near (120, 64, -30)"), lines);
    }

    @Test
    void twoCreeperBlastsAtDifferentTimesStaySeparate() {
        Actor creeper = Actor.cause("creeper");
        List<BlockLogRecord> list = List.of(
                rec(60_000L, creeper, Action.EXPLOSION, "minecraft:dirt", 1, ""),
                rec(60_000L, creeper, Action.EXPLOSION, "minecraft:dirt", 1, ""),
                rec(60_300L, creeper, Action.EXPLOSION, "minecraft:dirt", 1, ""));
        List<String> lines = ResultFormatter.lines(list, NOW, T);
        assertEquals(List.of(
                "1m ago  creeper blew up 2 blocks  near (120, 64, -30)",
                "1m ago  creeper blew up 1 block  near (120, 64, -30)"), lines);
    }

    private static UUID STEVE_ID() {
        return UUID.fromString("11111111-2222-3333-4444-555555555555");
    }

    @Test
    void explosionsFarApartInTimeOrActorStaySeparate() {
        Actor tnt = Actor.cause("tnt");
        List<BlockLogRecord> list = List.of(
                rec(60_000L, tnt, Action.EXPLOSION, "minecraft:dirt", 1, ""),
                rec(60_000L, tnt, Action.EXPLOSION, "minecraft:dirt", 1, ""),
                rec(70_000L, tnt, Action.EXPLOSION, "minecraft:dirt", 1, ""),
                rec(70_100L, Actor.cause("creeper"), Action.EXPLOSION, "minecraft:dirt", 1, ""));
        List<String> lines = ResultFormatter.lines(list, NOW, T);
        assertEquals(List.of(
                "1m ago  tnt blew up 2 blocks  near (120, 64, -30)",
                "1m ago  tnt blew up 1 block  near (120, 64, -30)",
                "1m ago  creeper blew up 1 block  near (120, 64, -30)"), lines);
    }

    @Test
    void kill() {
        assertEquals("5m ago  Steve killed Alex with minecraft:diamond_sword  (120, 64, -30)",
                one(rec(300_000L, STEVE, Action.KILL, "Alex", 1, "minecraft:diamond_sword")));
        assertEquals("5m ago  Steve killed minecraft:cow  (120, 64, -30)",
                one(rec(300_000L, STEVE, Action.KILL, "minecraft:cow", 1, "")));
    }

    @Test
    void death() {
        assertEquals("30s ago  Steve died to minecraft:zombie  (120, 64, -30)",
                one(rec(30_000L, STEVE, Action.DEATH, "minecraft:zombie", 1, "")));
    }

    @Test
    void command() {
        assertEquals("5m ago  Steve ran /home base  (120, 64, -30)",
                one(rec(300_000L, STEVE, Action.COMMAND, "home", 1, "home base")));
        assertEquals("5m ago  Steve ran /home base  (120, 64, -30)",
                one(rec(300_000L, STEVE, Action.COMMAND, "home", 1, "/home base")));
        assertEquals("5m ago  Steve ran /msg  (120, 64, -30)",
                one(rec(300_000L, STEVE, Action.COMMAND, "msg", 1, "msg")));
    }

    @Test
    void commandTextWithPlaceholdersShowsLiterally() {
        assertEquals("5m ago  Steve ran /x {3} {0} {5}  (120, 64, -30)",
                one(rec(300_000L, STEVE, Action.COMMAND, "x", 1, "x {3} {0} {5}")));
        assertEquals("The filter player: needs a value.", T.get("blocklog.search.emptyValue", "player"));
    }

    @Test
    void containerTake() {
        assertEquals("5m ago  Alex took 32× minecraft:diamond  from minecraft:chest (120, 64, -30)",
                one(rec(300_000L, ALEX, Action.CONTAINER_TAKE, "minecraft:diamond", 32, "minecraft:chest")));
    }

    @Test
    void containerPut() {
        assertEquals("5m ago  Alex put 8× minecraft:dirt  into minecraft:barrel (120, 64, -30)",
                one(rec(300_000L, ALEX, Action.CONTAINER_PUT, "minecraft:dirt", 8, "minecraft:barrel")));
    }

    @Test
    void enderChest() {
        assertEquals("5m ago  Alex put 8× minecraft:dirt  into their ender chest (120, 64, -30)",
                one(rec(300_000L, ALEX, Action.CONTAINER_PUT, "minecraft:dirt", 8, "ender")));
        assertEquals("5m ago  Alex took 8× minecraft:dirt  from their ender chest (120, 64, -30)",
                one(rec(300_000L, ALEX, Action.CONTAINER_TAKE, "minecraft:dirt", 8, "ender")));
    }

    @Test
    void ageUnits() {
        assertEquals("3d ago  Steve placed minecraft:stone  (120, 64, -30)",
                one(rec(3 * 86_400_000L + 5_000L, STEVE, Action.PLACE, "minecraft:stone", 1, "")));
        assertEquals("0s ago  Steve placed minecraft:stone  (120, 64, -30)",
                one(rec(-5_000L, STEVE, Action.PLACE, "minecraft:stone", 1, "")));
    }

    @Test
    void emptyListAndTexts() {
        assertEquals(List.of(), ResultFormatter.lines(List.of(), NOW, T));
        assertEquals("No matching records found.", ResultFormatter.nothingFound(T));
        assertEquals("Block log results, page 2 of 5", ResultFormatter.header(2, 5, T));
        assertEquals("Showing the newest 2,000 records; narrow your search to see older ones.",
                ResultFormatter.truncated(T));
        assertEquals(10, ResultFormatter.PAGE_SIZE);
        assertEquals(2000, ResultFormatter.MAX_ROWS);
    }

    @Test
    void entriesCarryTheRecordPositionAndOneEntryPerBlast() {
        Actor tnt = Actor.cause("tnt");
        List<BlockLogRecord> list = List.of(
                new BlockLogRecord(NOW - 1000, "minecraft:the_nether", 5, 70, -8, STEVE, Action.PLACE,
                        "minecraft:stone", 1, ""),
                new BlockLogRecord(NOW - 2000, "minecraft:overworld", 1, 2, 3, tnt, Action.EXPLOSION,
                        "minecraft:dirt", 1, ""),
                new BlockLogRecord(NOW - 2000, "minecraft:overworld", 9, 9, 9, tnt, Action.EXPLOSION,
                        "minecraft:dirt", 1, ""));
        List<ResultLine> entries = ResultFormatter.entries(list, NOW, T);
        assertEquals(2, entries.size());
        assertEquals(new Position("minecraft:the_nether", 5, 70, -8), entries.get(0).at());
        assertEquals("1s ago  Steve placed minecraft:stone  (5, 70, -8)", entries.get(0).text());
        assertEquals(new Position("minecraft:overworld", 1, 2, 3), entries.get(1).at());
        assertEquals(ResultFormatter.lines(list, NOW, T),
                entries.stream().map(ResultLine::text).toList());
    }

    @Test
    void coordinatesAreFoundAtTheEndEvenWhenTheCommandRepeatsThem() {
        BlockLogRecord cmd = new BlockLogRecord(NOW - 1000, "minecraft:overworld", 1, 2, 3, STEVE,
                Action.COMMAND, "tp", 1, "/tp @s (1, 2, 3)");
        ResultLine line = ResultFormatter.entries(List.of(cmd), NOW, T).get(0);
        assertEquals("1s ago  Steve ran /tp @s (1, 2, 3)  (1, 2, 3)", line.text());
        assertEquals("(1, 2, 3)", line.coordinates());
        assertEquals(line.text().length() - "(1, 2, 3)".length(), line.coordinatesIndex());
    }

    @Test
    void coordinatesIndexIsMinusOneWhenTheTextHasNone() {
        assertEquals(-1, new ResultLine("no place here", new Position("w", 1, 2, 3)).coordinatesIndex());
    }

    @Test
    void rollbackSummaryLine() {
        BlockLogRecord r = new BlockLogRecord(NOW - 60_000L, "minecraft:overworld", 10, 70, -5, Actor.cause("console"),
                Action.ROLLBACK, "player:Griefer time:1h", 1240, "");
        assertEquals("1m ago  console rolled back 1240 changes (player:Griefer time:1h)  (10, 70, -5)", one(r));
    }

    @Test
    void undoSummaryLine() {
        BlockLogRecord r = new BlockLogRecord(NOW - 60_000L, "minecraft:overworld", 10, 70, -5, STEVE,
                Action.UNDO, "radius:10 time:2h", 37, "");
        assertEquals("1m ago  Steve undid a rollback (radius:10 time:2h), 37 spots put back  (10, 70, -5)", one(r));
    }

    @Test
    void rolledBackRecordsSaySo() {
        BlockLogRecord r = new BlockLogRecord(NOW - 7_200_000L, "minecraft:overworld", 120, 64, -30, STEVE,
                Action.BREAK, "minecraft:chest", 1, "", "", null, PayloadRule.NONE, 3);
        ResultLine line = ResultFormatter.entries(List.of(r), NOW, T).get(0);
        assertEquals("2h ago  Steve broke minecraft:chest  (120, 64, -30) (rolled back)", line.text());
        assertEquals("(120, 64, -30)", line.text().substring(line.coordinatesIndex(),
                line.coordinatesIndex() + line.coordinates().length()));
    }

    @Test
    void aBlastPartlyRolledBackIsShownAsTwoLines() {
        Actor tnt = Actor.cause("tnt");
        List<BlockLogRecord> list = List.of(
                new BlockLogRecord(NOW - 60_000L, "minecraft:overworld", 120, 64, -30, tnt, Action.EXPLOSION,
                        "minecraft:dirt", 1, "", "", null, PayloadRule.NONE, 4),
                new BlockLogRecord(NOW - 60_000L, "minecraft:overworld", 120, 64, -30, tnt, Action.EXPLOSION,
                        "minecraft:dirt", 1, "", "", null, PayloadRule.NONE, 4),
                new BlockLogRecord(NOW - 60_000L, "minecraft:overworld", 120, 64, -30, tnt, Action.EXPLOSION,
                        "minecraft:dirt", 1, ""));
        assertEquals(List.of(
                "1m ago  tnt blew up 2 blocks  near (120, 64, -30) (rolled back)",
                "1m ago  tnt blew up 1 block  near (120, 64, -30)"), ResultFormatter.lines(list, NOW, T));
    }
}
