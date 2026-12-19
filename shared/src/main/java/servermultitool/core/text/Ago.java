package servermultitool.core.text;

/** Formats elapsed time for staff-facing lines. */
public final class Ago {
    private Ago() {
    }

    /** Whole seconds with an "s" suffix; negative spans count as 0s. */
    public static String seconds(long elapsedMillis) {
        return Math.max(0, elapsedMillis) / 1000 + "s";
    }

    /** Largest whole unit, e.g. "45s ago", "5m ago", "2h ago", "3d ago"; negative spans count as 0s. */
    public static String compact(long elapsedMillis) {
        long s = Math.max(0, elapsedMillis) / 1000;
        if (s < 60) {
            return s + "s ago";
        }
        if (s < 3600) {
            return s / 60 + "m ago";
        }
        if (s < 86_400) {
            return s / 3600 + "h ago";
        }
        return s / 86_400 + "d ago";
    }
}
