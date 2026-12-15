package servermultitool.core.playtime;

import java.util.Locale;

/** Readable durations: "5m", "10h", "1h30m", "1d". */
public final class TimeText {
    private TimeText() {}

    /** Longest time accepted: 100 years. */
    private static final long MAX_SECONDS = 100L * 365 * 86_400;

    /** Like {@link #parseSeconds}, but zero is fine too: "0", "0s", "0m". */
    public static long parseAllowZero(String text) {
        return text != null && text.strip().equals("0") ? 0 : parse(text);
    }

    /** More than zero: a sequence of {@code <number><unit>} (units d, h, m, s; case and spaces ignored) into seconds. */
    public static long parseSeconds(String text) {
        long total = parse(text);
        if (total <= 0) throw new IllegalArgumentException("time must be more than zero: " + text);
        return total;
    }

    private static long parse(String text) {
        if (text == null) throw new IllegalArgumentException("no time given");
        String s = text.replace(" ", "").toLowerCase(Locale.ROOT);
        if (s.isEmpty()) throw new IllegalArgumentException("no time given");
        long total = 0;
        long number = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                number = (number < 0 ? 0 : number) * 10 + (c - '0');
                if (number > 1_000_000_000L) throw new IllegalArgumentException("time too large: " + text);
                continue;
            }
            long unit = switch (c) {
                case 'd' -> 86400;
                case 'h' -> 3600;
                case 'm' -> 60;
                case 's' -> 1;
                default -> throw new IllegalArgumentException("unknown unit '" + c + "' in " + text);
            };
            if (number < 0) throw new IllegalArgumentException("missing number before '" + c + "' in " + text);
            total += number * unit;
            if (total > MAX_SECONDS) throw new IllegalArgumentException("time too large");
            number = -1;
        }
        if (number >= 0) throw new IllegalArgumentException("missing unit after the number in " + text);
        return total;
    }

    /** Formats seconds as hours/minutes/seconds, largest first, zero parts left out ("0s" for zero). */
    public static String format(long seconds) {
        if (seconds <= 0) return "0s";
        long h = seconds / 3600, m = (seconds % 3600) / 60, s = seconds % 60;
        StringBuilder b = new StringBuilder();
        if (h > 0) b.append(h).append('h');
        if (m > 0) b.append(m).append('m');
        if (s > 0) b.append(s).append('s');
        return b.toString();
    }
}
