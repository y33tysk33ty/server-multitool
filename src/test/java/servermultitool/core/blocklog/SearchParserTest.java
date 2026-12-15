package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class SearchParserTest {
    private static final long NOW = 10_000_000_000L;
    private static final long DAY = 86_400_000L;
    private static final BlockLogSettings S = BlockLogSettings.DEFAULTS;
    private static final Optional<Position> HERE =
            Optional.of(new Position("minecraft:overworld", 100, 64, -20));
    private static final Function<String, Optional<String>> KEYS =
            n -> n.equalsIgnoreCase("Steve") ? Optional.of("uuid-steve") : Optional.empty();

    private static SearchQuery ok(String args, Optional<Position> here) {
        SearchParser.Result r = SearchParser.parse(args, NOW, here, S, KEYS);
        assertTrue(r instanceof SearchParser.Ok, "expected Ok but got " + r);
        return ((SearchParser.Ok) r).query();
    }

    private static SearchParser.Error err(String args, Optional<Position> here) {
        SearchParser.Result r = SearchParser.parse(args, NOW, here, S, KEYS);
        assertTrue(r instanceof SearchParser.Error, "expected Error but got " + r);
        return (SearchParser.Error) r;
    }

    @Test
    void playerTimeAndActions() {
        SearchQuery q = ok("player:Steve time:2d action:break action:container", HERE);
        assertEquals(Optional.of("uuid-steve"), q.actorKey());
        assertEquals(NOW - 2 * DAY, q.sinceMillis());
        assertEquals(Set.of(Action.BREAK, Action.CONTAINER_PUT, Action.CONTAINER_TAKE), q.actions());
        assertEquals(1, q.page());
    }

    @Test
    void timeUnits() {
        assertEquals(NOW - 45_000L, ok("time:45s", HERE).sinceMillis());
        assertEquals(NOW - 30 * 60_000L, ok("time:30m", HERE).sinceMillis());
        assertEquals(NOW - 12 * 3_600_000L, ok("time:12h", HERE).sinceMillis());
        assertEquals(NOW - 14 * DAY, ok("TIME:2w", HERE).sinceMillis());
    }

    @Test
    void defaultsApplyForPlayerAndEmptyText() {
        SearchQuery q = ok("", HERE);
        assertEquals(NOW - 3 * DAY, q.sinceMillis());
        assertEquals(10, q.radius());
        assertEquals(Optional.of("minecraft:overworld"), q.world());
        assertEquals(100, q.center().get()[0]);
        assertEquals(64, q.center().get()[1]);
        assertEquals(-20, q.center().get()[2]);
        assertTrue(q.actorKey().isEmpty());
    }

    @Test
    void badTimeIsAnError() {
        assertEquals("blocklog.search.badTime", err("time:5x", HERE).textKey());
        assertEquals("blocklog.search.badTime", err("time:0d", HERE).textKey());
        assertEquals("blocklog.search.badTime", err("time:d", HERE).textKey());
        assertEquals("time:5x", err("time:5x", HERE).detail());
    }

    @Test
    void radiusOutOfRange() {
        assertEquals("blocklog.search.badRadius", err("radius:500", HERE).textKey());
        assertEquals("blocklog.search.badRadius", err("radius:0", HERE).textKey());
        assertEquals("blocklog.search.badRadius", err("radius:abc", HERE).textKey());
        assertEquals(25, ok("radius:25", HERE).radius());
    }

    @Test
    void consoleNeedsPlayerOrAt() {
        SearchParser.Error e = err("time:1d", Optional.empty());
        assertEquals("blocklog.search.needWhere", e.textKey());
        assertEquals("blocklog.search.needWhere", err("", Optional.empty()).textKey());
    }

    @Test
    void consoleWithAt() {
        SearchQuery q = ok("at:1,2,3,minecraft:overworld", Optional.empty());
        assertEquals(1, q.center().get()[0]);
        assertEquals(2, q.center().get()[1]);
        assertEquals(3, q.center().get()[2]);
        assertEquals(Optional.of("minecraft:overworld"), q.world());
        assertEquals(10, q.radius());
    }

    @Test
    void consoleWithPlayerOnlyHasNoArea() {
        SearchQuery q = ok("player:Steve", Optional.empty());
        assertTrue(q.center().isEmpty());
        assertTrue(q.world().isEmpty());
        assertEquals(Optional.of("uuid-steve"), q.actorKey());
    }

    @Test
    void inGamePlayerWithoutRadiusOrAtSearchesEverywhere() {
        SearchQuery q = ok("player:Steve", HERE);
        assertTrue(q.center().isEmpty());
        assertTrue(q.world().isEmpty());
        assertEquals(Optional.of("uuid-steve"), q.actorKey());
        SearchQuery byName = ok("player:Ghost time:1d", HERE);
        assertTrue(byName.center().isEmpty());
        assertTrue(byName.world().isEmpty());
    }

    @Test
    void inGamePlayerWithRadiusSearchesAroundYou() {
        SearchQuery q = ok("player:Steve radius:20", HERE);
        assertEquals(Optional.of("minecraft:overworld"), q.world());
        assertEquals(100, q.center().get()[0]);
        assertEquals(20, q.radius());
    }

    @Test
    void inGamePlayerWithAtSearchesThere() {
        SearchQuery q = ok("player:Steve at:5,6,7,minecraft:the_end", HERE);
        assertEquals(Optional.of("minecraft:the_end"), q.world());
        assertEquals(5, q.center().get()[0]);
        assertEquals(10, q.radius());
    }

    @Test
    void atWorldWithoutNamespaceGetsMinecraft() {
        assertEquals(Optional.of("minecraft:the_nether"), ok("at:1,2,3,the_nether", HERE).world());
        assertEquals(Optional.of("mod:dim"), ok("at:1,2,3,mod:dim", HERE).world());
    }

    @Test
    void atOverridesHere() {
        SearchQuery q = ok("at:5,6,7,minecraft:the_nether radius:3", HERE);
        assertEquals(5, q.center().get()[0]);
        assertEquals(Optional.of("minecraft:the_nether"), q.world());
        assertEquals(3, q.radius());
    }

    @Test
    void badAt() {
        assertEquals("blocklog.search.badAt", err("at:1,2,3", HERE).textKey());
        assertEquals("blocklog.search.badAt", err("at:1,x,3,w", HERE).textKey());
        assertEquals("blocklog.search.badAt", err("at:1,2,3,w,extra", HERE).textKey());
    }

    @Test
    void causePlayerUsesKey() {
        SearchQuery q = ok("player:#creeper", HERE);
        assertEquals(Optional.of("#creeper"), q.actorKey());
        assertTrue(q.actorName().isEmpty());
    }

    @Test
    void unknownPlayerFallsBackToName() {
        SearchQuery q = ok("player:Ghost", HERE);
        assertEquals(Optional.of("Ghost"), q.actorName());
        assertTrue(q.actorKey().isEmpty());
    }

    @Test
    void blockAndItemSetTargetWithNamespace() {
        assertEquals(Optional.of("minecraft:chest"), ok("block:chest", HERE).target());
        assertEquals(Optional.of("minecraft:diamond"), ok("item:diamond", HERE).target());
        assertEquals(Optional.of("mod:thing"), ok("block:mod:thing", HERE).target());
    }

    @Test
    void unknownFilterNamesIt() {
        SearchParser.Error e = err("colour:red", HERE);
        assertEquals("blocklog.search.unknownFilter", e.textKey());
        assertEquals("colour", e.detail());
        assertEquals("blocklog.search.unknownFilter", err("justaword", HERE).textKey());
    }

    @Test
    void emptyValueNeedsAValue() {
        for (String f : new String[] {"player", "time", "radius", "at", "action", "block", "item"}) {
            SearchParser.Error e = err(f + ":", HERE);
            assertEquals("blocklog.search.emptyValue", e.textKey());
            assertEquals(f, e.detail());
        }
        assertEquals("blocklog.search.unknownFilter", err("colour:", HERE).textKey());
    }

    @Test
    void unknownActionIsAnError() {
        assertEquals("blocklog.search.unknownAction", err("action:fly", HERE).textKey());
    }

    @Test
    void duplicatesAreErrors() {
        for (String key : new String[] {"player:Steve", "time:1d", "radius:5", "at:1,2,3,w"}) {
            SearchParser.Error e = err(key + " " + key, HERE);
            assertEquals("blocklog.search.duplicate", e.textKey());
            assertEquals(key.substring(0, key.indexOf(':')), e.detail());
        }
    }

    @Test
    void extraSpacesAreFine() {
        assertEquals(Optional.of("uuid-steve"), ok("  player:Steve   time:1d ", HERE).actorKey());
    }

    private static SearchParser.Result rollback(String args, Optional<Position> here) {
        return SearchParser.parseRollback(args, NOW, here, S, KEYS);
    }

    @Test
    void rollbackNeedsTimeAndPlayerOrArea() {
        assertEquals("blocklog.rollback.needTime",
                ((SearchParser.Error) rollback("player:Steve", HERE)).textKey());
        assertEquals("blocklog.rollback.needWho",
                ((SearchParser.Error) rollback("time:1h", HERE)).textKey());
        assertEquals("blocklog.rollback.needWho",
                ((SearchParser.Error) rollback("time:1h action:break", HERE)).textKey());
        assertEquals("blocklog.rollback.needTime", ((SearchParser.Error) rollback("", HERE)).textKey());
        // a bad filter is reported as in search
        assertEquals("blocklog.search.badTime", ((SearchParser.Error) rollback("time:x player:Steve", HERE)).textKey());

        SearchQuery byPlayer = ((SearchParser.Ok) rollback("time:1h player:Steve", HERE)).query();
        assertEquals(Optional.of("uuid-steve"), byPlayer.actorKey());
        assertEquals(Optional.empty(), byPlayer.center()); // everywhere
        assertEquals(NOW - 3_600_000L, byPlayer.sinceMillis());

        SearchQuery around = ((SearchParser.Ok) rollback("time:1h radius:5", HERE)).query();
        assertEquals(Optional.of("minecraft:overworld"), around.world());
        assertEquals(5, around.radius());

        SearchQuery at = ((SearchParser.Ok) rollback("time:1h at:1,2,3,overworld", Optional.empty())).query();
        assertEquals(Optional.of("minecraft:overworld"), at.world());
        // from the console a radius alone has no centre
        assertEquals("blocklog.search.needWhere",
                ((SearchParser.Error) rollback("time:1h radius:5", Optional.empty())).textKey());
    }

    @Test
    void rollbackOnlyLooksAtRecordsItCanUndo() {
        assertEquals(Set.of(Action.PLACE, Action.BREAK, Action.EXPLOSION, Action.CONTAINER_PUT,
                Action.CONTAINER_TAKE), ((SearchParser.Ok) rollback("time:1h player:Steve", HERE)).query().actions());
        assertEquals(Set.of(Action.BREAK), ((SearchParser.Ok) rollback("time:1h player:Steve action:break action:kill",
                HERE)).query().actions());
        SearchParser.Error e = (SearchParser.Error) rollback("time:1h player:Steve action:kill", HERE);
        assertEquals("blocklog.rollback.nothingToUndoAction", e.textKey());
    }

    @Test
    void playerFilterIsReadBackFromTheSavedFilters() {
        assertEquals(Optional.of("Griefer"), SearchParser.playerFilter("time:1h PLAYER:Griefer radius:5"));
        assertEquals(Optional.empty(), SearchParser.playerFilter("time:1h radius:5"));
        assertEquals(Optional.empty(), SearchParser.playerFilter(null));
    }
}
