package servermultitool.core.crash;

import java.util.Optional;

/**
 * What the detective knew at crash or freeze time. {@code kind} is {@code CRASH}, {@code WATCHDOG} or
 * {@code FREEZE}; {@code nearbyCounts} is one plain line about what and who was around {@code where};
 * {@code cause} is the fingerprint kind used for repeat counting (the exception class, or {@code FREEZE}).
 */
public record CrashNote(long timeMillis, String kind, ModGuess guess, Optional<String> where,
                        Optional<String> nearbyCounts, boolean alertSent, Optional<String> cause) {
    public CrashNote(long timeMillis, String kind, ModGuess guess, Optional<String> where,
                     Optional<String> nearbyCounts, boolean alertSent) {
        this(timeMillis, kind, guess, where, nearbyCounts, alertSent, Optional.empty());
    }

    public CrashNote withAlertSent(boolean sent) {
        return new CrashNote(timeMillis, kind, guess, where, nearbyCounts, sent, cause);
    }

    public CrashNote withKind(String newKind) {
        return new CrashNote(timeMillis, newKind, guess, where, nearbyCounts, alertSent, cause);
    }
}
