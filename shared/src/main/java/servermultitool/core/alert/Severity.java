package servermultitool.core.alert;

import java.util.Locale;
import java.util.Optional;

public enum Severity {
    INFO, WARNING, CRITICAL;

    public static Optional<Severity> parse(String s) {
        if (s == null) {
            return Optional.empty();
        }
        String t = s.trim().toUpperCase(Locale.ROOT);
        for (Severity v : values()) {
            if (v.name().equals(t)) {
                return Optional.of(v);
            }
        }
        return Optional.empty();
    }

    public boolean atLeast(Severity other) {
        return compareTo(other) >= 0;
    }
}
