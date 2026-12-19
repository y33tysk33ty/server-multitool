package servermultitool.core.blocklog;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** Turns the text after {@code /smt blocklog search} (or {@code rollback}) into a {@link SearchQuery}. */
public final class SearchParser {
    private static final int MIN_RADIUS = 1;
    private static final int MAX_RADIUS = 100;
    private static final Set<String> KNOWN_FILTERS =
            Set.of("player", "time", "radius", "at", "action", "block", "item");
    private static final long SECOND = 1000L;
    private static final long MINUTE = 60 * SECOND;
    private static final long HOUR = 60 * MINUTE;
    private static final long DAY = 24 * HOUR;
    private static final long WEEK = 7 * DAY;
    /** The records a rollback can undo. */
    private static final Set<Action> UNDOABLE = EnumSet.of(Action.PLACE, Action.BREAK, Action.EXPLOSION,
            Action.CONTAINER_PUT, Action.CONTAINER_TAKE);

    private SearchParser() {
    }

    public sealed interface Result permits Ok, Error {
    }

    public record Ok(SearchQuery query) implements Result {
    }

    /** {@code textKey} is a {@code blocklog.search.*} key; {@code detail} is its {0} argument. */
    public record Error(String textKey, String detail) implements Result {
    }

    public static Result parse(String args, long nowMillis, Optional<Position> here, BlockLogSettings s,
            Function<String, Optional<String>> playerKeyByName) {
        Optional<String> actorKey = Optional.empty();
        Optional<String> actorName = Optional.empty();
        Long since = null;
        Integer radius = null;
        Optional<Position> at = Optional.empty();
        Set<Action> actions = EnumSet.noneOf(Action.class);
        Optional<String> target = Optional.empty();
        Set<String> seen = new HashSet<>();

        String text = args == null ? "" : args.trim();
        if (!text.isEmpty()) {
            for (String word : text.split("\\s+")) {
                int colon = word.indexOf(':');
                if (colon <= 0) {
                    return new Error("blocklog.search.unknownFilter", word);
                }
                String key = word.substring(0, colon).toLowerCase(Locale.ROOT);
                if (colon == word.length() - 1) {
                    return KNOWN_FILTERS.contains(key)
                            ? new Error("blocklog.search.emptyValue", key)
                            : new Error("blocklog.search.unknownFilter", key);
                }
                String value = word.substring(colon + 1);
                if ((key.equals("player") || key.equals("time") || key.equals("radius") || key.equals("at"))
                        && !seen.add(key)) {
                    return new Error("blocklog.search.duplicate", key);
                }
                switch (key) {
                    case "player" -> {
                        if (value.startsWith("#")) {
                            actorKey = Optional.of(value);
                        } else {
                            Optional<String> uuid = playerKeyByName.apply(value);
                            if (uuid.isPresent()) {
                                actorKey = uuid;
                            } else {
                                actorName = Optional.of(value);
                            }
                        }
                    }
                    case "time" -> {
                        long span = parseSpan(value);
                        if (span <= 0) {
                            return new Error("blocklog.search.badTime", word);
                        }
                        since = nowMillis - span;
                    }
                    case "radius" -> {
                        Integer r = parsePositiveInt(value);
                        if (r == null || r < MIN_RADIUS || r > MAX_RADIUS) {
                            return new Error("blocklog.search.badRadius", word);
                        }
                        radius = r;
                    }
                    case "at" -> {
                        Position p = parseAt(value);
                        if (p == null) {
                            return new Error("blocklog.search.badAt", word);
                        }
                        at = Optional.of(p);
                    }
                    case "action" -> {
                        Optional<Set<Action>> a = Action.filterWord(value.toLowerCase(Locale.ROOT));
                        if (a.isEmpty()) {
                            return new Error("blocklog.search.unknownAction", value);
                        }
                        actions.addAll(a.get());
                    }
                    case "block", "item" -> target = Optional.of(withNamespace(value));
                    default -> {
                        return new Error("blocklog.search.unknownFilter", key);
                    }
                }
            }
        }

        boolean byPlayer = actorKey.isPresent() || actorName.isPresent();
        if (here.isEmpty() && !byPlayer && at.isEmpty()) {
            return new Error("blocklog.search.needWhere", "");
        }
        // a player search with no place given covers all worlds, so an item can be followed anywhere
        Optional<Position> centre = at.isPresent() ? at
                : byPlayer && radius == null ? Optional.empty()
                : here;
        long sinceMillis = since != null ? since : nowMillis - s.defaultSearchDays() * DAY;
        int r = radius != null ? radius : s.defaultSearchRadius();
        SearchQuery q = new SearchQuery(actorKey, actorName, sinceMillis, centre.map(Position::world),
                centre.map(p -> new int[] {p.x(), p.y(), p.z()}), r, actions, target, 1);
        return new Ok(q);
    }

    /**
     * The filters of {@code /smt blocklog rollback}: as for search, but {@code time:} is required, and so is
     * {@code player:} or an area ({@code radius:} or {@code at:}), so a bare command can't roll back the whole
     * server. Only records a rollback can undo are looked at (places, breaks, explosions, puts and takes).
     */
    public static Result parseRollback(String args, long nowMillis, Optional<Position> here, BlockLogSettings s,
            Function<String, Optional<String>> playerKeyByName) {
        Result r = parse(args, nowMillis, here, s, playerKeyByName);
        if (r instanceof Error) {
            return r;
        }
        Set<String> keys = new HashSet<>();
        String text = args == null ? "" : args.trim();
        if (!text.isEmpty()) {
            for (String word : text.split("\\s+")) {
                keys.add(word.substring(0, word.indexOf(':')).toLowerCase(Locale.ROOT));
            }
        }
        if (!keys.contains("time")) {
            return new Error("blocklog.rollback.needTime", "");
        }
        if (!keys.contains("player") && !keys.contains("radius") && !keys.contains("at")) {
            return new Error("blocklog.rollback.needWho", "");
        }
        SearchQuery q = ((Ok) r).query();
        Set<Action> actions = EnumSet.copyOf(UNDOABLE);
        if (!q.actions().isEmpty()) {
            actions.retainAll(q.actions());
            if (actions.isEmpty()) {
                return new Error("blocklog.rollback.nothingToUndoAction", "");
            }
        }
        return new Ok(new SearchQuery(q.actorKey(), q.actorName(), q.sinceMillis(), q.world(), q.center(), q.radius(),
                actions, q.target(), q.page()));
    }

    /** The name given with {@code player:} in saved filters text, if any. */
    public static Optional<String> playerFilter(String filters) {
        if (filters == null) {
            return Optional.empty();
        }
        for (String word : filters.trim().split("\\s+")) {
            if (word.toLowerCase(Locale.ROOT).startsWith("player:") && word.length() > "player:".length()) {
                return Optional.of(word.substring("player:".length()));
            }
        }
        return Optional.empty();
    }

    /** Milliseconds for values like {@code 30m}; 0 when malformed or not positive. */
    private static long parseSpan(String value) {
        if (value.length() < 2) {
            return 0;
        }
        Integer n = parsePositiveInt(value.substring(0, value.length() - 1));
        if (n == null) {
            return 0;
        }
        long unit = switch (Character.toLowerCase(value.charAt(value.length() - 1))) {
            case 's' -> SECOND;
            case 'm' -> MINUTE;
            case 'h' -> HOUR;
            case 'd' -> DAY;
            case 'w' -> WEEK;
            default -> 0;
        };
        return n * unit;
    }

    private static Integer parsePositiveInt(String v) {
        if (v.isEmpty() || v.length() > 9) {
            return null;
        }
        for (int i = 0; i < v.length(); i++) {
            if (!Character.isDigit(v.charAt(i))) {
                return null;
            }
        }
        int n = Integer.parseInt(v);
        return n > 0 ? n : null;
    }

    private static Position parseAt(String value) {
        String[] parts = value.split(",", -1);
        if (parts.length != 4 || parts[3].isBlank()) {
            return null;
        }
        try {
            return new Position(withNamespace(parts[3]), Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The id with {@code minecraft:} in front when it has no namespace, for example {@code the_nether}. */
    public static String withNamespace(String id) {
        return id.contains(":") ? id : "minecraft:" + id;
    }
}
