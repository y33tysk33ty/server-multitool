package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.core.text.Texts;

class ResultPagesTest {
    private static final long NOW = 100_000_000L;
    private static final Texts T = Texts.loadDefault();
    private static final Actor STEVE = Actor.player(UUID.fromString("11111111-2222-3333-4444-555555555555"), "Steve");

    private static List<ResultLine> lines(int n) {
        List<ResultLine> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new ResultLine("line " + i, new Position("minecraft:overworld", i, 64, 0)));
        }
        return out;
    }

    private static List<BlockLogRecord> places(int n) {
        List<BlockLogRecord> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new BlockLogRecord(NOW - i, "minecraft:overworld", i, 64, 0, STEVE, Action.PLACE,
                    "minecraft:stone", 1, ""));
        }
        return out;
    }

    @Test
    void emptyResultHasOnePageAndNoLines() {
        ResultPages p = new ResultPages(List.of(), false);
        assertTrue(p.isEmpty());
        assertEquals(1, p.pageCount());
        assertEquals(List.of(), p.page(1));
        assertTrue(p.hasPage(1));
    }

    @Test
    void pagesHoldPageSizeLinesEach() {
        ResultPages p = new ResultPages(lines(25), false);
        assertEquals(3, p.pageCount());
        assertEquals(10, p.page(1).size());
        assertEquals("line 0", p.page(1).get(0).text());
        assertEquals("line 10", p.page(2).get(0).text());
        assertEquals(5, p.page(3).size());
        assertEquals("line 24", p.page(3).get(4).text());
    }

    @Test
    void exactMultipleOfPageSizeHasNoEmptyTrailingPage() {
        assertEquals(2, new ResultPages(lines(20), false).pageCount());
    }

    @Test
    void pagesOutsideTheRangeAreMissing() {
        ResultPages p = new ResultPages(lines(25), false);
        assertFalse(p.hasPage(0));
        assertFalse(p.hasPage(4));
        assertEquals(List.of(), p.page(4));
        assertEquals(List.of(), p.page(0));
    }

    @Test
    void truncationShowsOnlyOnTheLastPage() {
        ResultPages p = new ResultPages(lines(25), true);
        assertFalse(p.truncatedOn(1));
        assertFalse(p.truncatedOn(2));
        assertTrue(p.truncatedOn(3));
        assertFalse(new ResultPages(lines(25), false).truncatedOn(3));
    }

    @Test
    void fromRecordsIsTruncatedOnlyWhenMaxRowsCameBack() {
        ResultPages full = ResultPages.from(places(ResultFormatter.MAX_ROWS), NOW, T);
        assertTrue(full.truncatedOn(full.pageCount()));
        assertEquals(ResultFormatter.MAX_ROWS / ResultFormatter.PAGE_SIZE, full.pageCount());
        ResultPages fewer = ResultPages.from(places(ResultFormatter.MAX_ROWS - 1), NOW, T);
        assertFalse(fewer.truncatedOn(fewer.pageCount()));
    }

    @Test
    void fromRecordsPagesFormattedLinesSoBlastsCountOnce() {
        Actor tnt = Actor.cause("tnt");
        List<BlockLogRecord> recs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            recs.add(new BlockLogRecord(NOW - 5, "minecraft:overworld", i, 64, 0, tnt, Action.EXPLOSION,
                    "minecraft:dirt", 1, ""));
        }
        ResultPages p = ResultPages.from(recs, NOW, T);
        assertEquals(1, p.pageCount());
        assertEquals(1, p.page(1).size());
    }
}
