package servermultitool.core.blocklog;

import java.util.ArrayList;
import java.util.List;
import servermultitool.core.text.Ago;
import servermultitool.core.text.Texts;

/** Turns found records into plain-English chat lines. */
public final class ResultFormatter {
    public static final int PAGE_SIZE = 10;
    public static final int MAX_ROWS = 2000;
    private static final String ENDER = "ender";

    private ResultFormatter() {
    }

    /** One line per record, newest first as given; blocks of one blast become one line. */
    public static List<String> lines(List<BlockLogRecord> records, long nowMillis, Texts t) {
        return entries(records, nowMillis, t).stream().map(ResultLine::text).toList();
    }

    /** Like {@link #lines}, with the spot each line is about (a blast's newest block). */
    public static List<ResultLine> entries(List<BlockLogRecord> records, long nowMillis, Texts t) {
        List<ResultLine> out = new ArrayList<>();
        int i = 0;
        while (i < records.size()) {
            BlockLogRecord r = records.get(i);
            Position at = new Position(r.world(), r.x(), r.y(), r.z());
            if (r.action() == Action.EXPLOSION) {
                int j = i + 1;
                while (j < records.size() && sameBlast(r, records.get(j))) {
                    j++;
                }
                out.add(new ResultLine(explosion(r, j - i, nowMillis, t) + rolledBack(r, t), at));
                i = j;
            } else {
                out.add(new ResultLine(line(r, nowMillis, t) + rolledBack(r, t), at));
                i++;
            }
        }
        return out;
    }

    public static String header(int page, int pages, Texts t) {
        return t.get("blocklog.result.header", page, pages);
    }

    public static String nothingFound(Texts t) {
        return t.get("blocklog.result.nothing");
    }

    public static String truncated(Texts t) {
        return t.get("blocklog.result.truncated");
    }

    /**
     * Every block of one blast is recorded with one clock reading, so a blast is the same time and the same
     * actor (key and display: a creeper targeting Steve is stored under Steve's key but is not Steve). Blocks a
     * rollback put back are shown apart from the rest of their blast.
     */
    private static boolean sameBlast(BlockLogRecord first, BlockLogRecord other) {
        return other.action() == Action.EXPLOSION
                && other.actor().equals(first.actor())
                && other.world().equals(first.world())
                && other.timeMillis() == first.timeMillis()
                && (other.rollbackId() != 0) == (first.rollbackId() != 0);
    }

    /** " (rolled back)" for a record a rollback undid, else nothing. */
    private static String rolledBack(BlockLogRecord r, Texts t) {
        return r.rollbackId() != 0 ? t.get("blocklog.result.rolledBack") : "";
    }

    private static String explosion(BlockLogRecord r, int count, long now, Texts t) {
        String key = count == 1 ? "blocklog.result.explosion.one" : "blocklog.result.explosion";
        return t.get(key, Ago.compact(now - r.timeMillis()), r.actor().display(), count, r.x(), r.y(), r.z());
    }

    private static String line(BlockLogRecord r, long now, Texts t) {
        String ago = Ago.compact(now - r.timeMillis());
        String who = r.actor().display();
        Object x = r.x();
        Object y = r.y();
        Object z = r.z();
        return switch (r.action()) {
            case PLACE -> t.get("blocklog.result.place", ago, who, r.target(), x, y, z);
            case BREAK -> t.get("blocklog.result.break", ago, who, r.target(), x, y, z);
            case KILL -> r.detail().isEmpty()
                    ? t.get("blocklog.result.kill", ago, who, r.target(), x, y, z)
                    : t.get("blocklog.result.killWith", ago, who, r.target(), r.detail(), x, y, z);
            case DEATH -> t.get("blocklog.result.death", ago, who, r.target(), x, y, z);
            case COMMAND -> t.get("blocklog.result.command", ago, who, x, y, z, commandText(r));
            case CONTAINER_PUT -> container("put", r, ago, who, t);
            case CONTAINER_TAKE -> container("take", r, ago, who, t);
            case EXPLOSION -> explosion(r, 1, now, t);
            // the staff member's filters text goes last, so braces in it are never filled in
            case ROLLBACK -> t.get("blocklog.result.rollback", ago, who, r.amount(), x, y, z, r.target());
            case UNDO -> t.get("blocklog.result.undo", ago, who, r.amount(), x, y, z, r.target());
        };
    }

    private static String commandText(BlockLogRecord r) {
        String text = r.detail().isEmpty() ? r.target() : r.detail();
        return text.startsWith("/") ? text.substring(1) : text;
    }

    private static String container(String verb, BlockLogRecord r, String ago, String who, Texts t) {
        String key = "blocklog.result." + verb + (ENDER.equals(r.detail()) ? "Ender" : "");
        return t.get(key, ago, who, r.amount(), r.target(), r.detail(), r.x(), r.y(), r.z());
    }
}
