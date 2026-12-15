package servermultitool.core.crash;

import java.util.Locale;

/** How sure the detective is about a crash or freeze culprit. */
public enum CrashConfidence {
    CERTAIN, LIKELY, POSSIBLE;

    /** The {@code Texts} key holding the plain word for this level. */
    public String textKey() {
        return "crash.confidence." + name().toLowerCase(Locale.ROOT);
    }
}
