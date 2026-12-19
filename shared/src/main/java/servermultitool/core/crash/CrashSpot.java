package servermultitool.core.crash;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import servermultitool.core.alert.Location;
import servermultitool.core.text.Texts;

/**
 * What and where a crash happened, read from the vanilla crash report's categories (as each category prints itself:
 * a {@code -- Title --} line, then {@code \tKey: value} lines). {@code dimension} is empty when the report has none.
 */
public record CrashSpot(String what, String dimension, int x, int y, int z) {
    private static final Pattern WORLD_POS = Pattern.compile("World: \\((-?\\d+),(-?\\d+),(-?\\d+)\\)");

    /** The first category that carries a block position, with the thing it names; empty when none does. */
    public static Optional<CrashSpot> fromCategories(List<String> categories) {
        try {
            if (categories == null) {
                return Optional.empty();
            }
            String dimension = "";
            CrashSpot found = null;
            for (String cat : categories) {
                if (cat == null) {
                    continue;
                }
                String what = null;
                int[] pos = null;
                for (String raw : cat.split("\n")) {
                    if (!raw.startsWith("\t")) {
                        continue;
                    }
                    String line = raw.substring(1);
                    int colon = line.indexOf(": ");
                    if (colon <= 0) {
                        continue;
                    }
                    String key = line.substring(0, colon);
                    String value = line.substring(colon + 2).trim();
                    switch (key) {
                        case "Level dimension" -> dimension = value;
                        case "Name" -> what = what == null ? before(value, " // ") : what;
                        case "Entity Type" -> what = what == null ? before(value, " (") : what;
                        case "Block location", "Entity's Block location" -> {
                            if (pos == null) {
                                Matcher m = WORLD_POS.matcher(value);
                                if (m.find()) {
                                    pos = new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                                            Integer.parseInt(m.group(3))};
                                }
                            }
                        }
                        default -> {
                        }
                    }
                }
                if (found == null && pos != null) {
                    found = new CrashSpot(what == null ? "" : what, "", pos[0], pos[1], pos[2]);
                }
            }
            if (found == null) {
                return Optional.empty();
            }
            return Optional.of(new CrashSpot(found.what(), dimension, found.x(), found.y(), found.z()));
        } catch (RuntimeException | OutOfMemoryError e) {
            return Optional.empty();
        }
    }

    /** Plain words: "examplemachines:grinder at Overworld 10/64/-20", or just the place. */
    public String describe(Texts t) {
        String place = dimension.isEmpty() ? x + "/" + y + "/" + z : new Location(dimension, x, y, z).describe();
        return what.isEmpty() ? place : t.get("crash.where.thing", what, place);
    }

    private static String before(String value, String sep) {
        int i = value.indexOf(sep);
        return (i > 0 ? value.substring(0, i) : value).trim();
    }
}
