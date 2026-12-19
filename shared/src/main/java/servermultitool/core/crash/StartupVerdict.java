package servermultitool.core.crash;

import java.util.Optional;

/** What happened to the server last time, decided at startup. */
public final class StartupVerdict {
    public enum Kind { CLEAN, CRASH, FREEZE_KILLED, HARD_KILL_SIGNS, HARD_KILL_QUIET }

    private StartupVerdict() {
    }

    /** A crash note or a vanilla report gives one CRASH, however many of them exist. */
    public static Kind decide(boolean markerPresent, Optional<CrashNote> crashNote, Optional<CrashNote> freezeNote,
                              boolean vanillaReportSinceMarker, boolean signs) {
        if (crashNote.isPresent() || vanillaReportSinceMarker) {
            return Kind.CRASH;
        }
        if (freezeNote.isPresent()) {
            return Kind.FREEZE_KILLED;
        }
        if (markerPresent) {
            return signs ? Kind.HARD_KILL_SIGNS : Kind.HARD_KILL_QUIET;
        }
        return Kind.CLEAN;
    }
}
