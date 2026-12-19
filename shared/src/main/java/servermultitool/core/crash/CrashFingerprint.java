package servermultitool.core.crash;

import java.util.ArrayList;
import java.util.List;

/** Groups repeats of the same problem: top mod, kind and the top 3 non-plumbing frames (no line numbers). */
public record CrashFingerprint(String modId, String kind, List<String> topFrames) {
    public static final String FREEZE = "FREEZE";
    private static final int FRAMES = 3;

    public CrashFingerprint {
        topFrames = List.copyOf(topFrames);
    }

    /** {@code kind} is the exception class name, or {@link #FREEZE}. */
    public static CrashFingerprint of(ModGuess g, String kind) {
        List<String> frames = new ArrayList<>();
        for (StackTraceElement e : g.topFrames()) {
            if (frames.size() == FRAMES) {
                break;
            }
            frames.add(e.getClassName() + "#" + e.getMethodName());
        }
        return new CrashFingerprint(g.modId(), kind, frames);
    }
}
