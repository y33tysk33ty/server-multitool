package servermultitool.core.crash;

import java.util.List;
import servermultitool.core.text.ModLabel;

/** The detective's best guess at which mod caused a crash or freeze. */
public record ModGuess(String modId, CrashConfidence confidence, List<String> runnersUp,
                       List<StackTraceElement> topFrames) {
    public static final String UNKNOWN = "unknown";
    /** The game's own code (no mod frame in the stack). */
    public static final String MINECRAFT = ModLabel.MINECRAFT;

    public ModGuess {
        runnersUp = List.copyOf(runnersUp);
        topFrames = List.copyOf(topFrames);
    }
}
