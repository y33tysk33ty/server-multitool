package servermultitool.core.crash;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import servermultitool.core.lag.PackageModIndex;

/** Turns stack samples taken during a freeze into plain findings. Never throws. */
public final class FreezeAnalysis {
    private FreezeAnalysis() { }

    public static FreezeFindings analyse(List<StackTraceElement[]> samples, PackageModIndex idx,
                                         Function<String, Optional<String>> mixinOwner,
                                         Function<ModGuess, Optional<ActivityHint>> recentActivity,
                                         long frozenMillis) {
        ModGuess guess;
        try {
            guess = CrashAttribution.attributeSamples(samples, idx, mixinOwner);
        } catch (RuntimeException | OutOfMemoryError e) {
            guess = new ModGuess(ModGuess.UNKNOWN, CrashConfidence.POSSIBLE, List.of(), List.of());
        }
        String doing = guess.topFrames().isEmpty() ? "" : plain(guess.topFrames().get(0));
        Optional<String> where = Optional.empty();
        Optional<String> player = Optional.empty();
        try {
            Optional<ActivityHint> hint = recentActivity.apply(guess);
            if (hint != null && hint.isPresent()) {
                where = hint.get().where();
                player = hint.get().player();
            }
        } catch (RuntimeException | OutOfMemoryError e) {
            // no activity hint; the findings still stand
        }
        return new FreezeFindings(guess, doing, where, player, frozenMillis);
    }

    /**
     * "Class.method" for a frame. Obfuscated names (m_123_) and lambdas are made readable where possible: a lambda
     * gives the method it came from, an obfuscated name gives "Class code".
     */
    public static String plain(StackTraceElement e) {
        String cls = e.getClassName();
        String simple = cls.substring(cls.lastIndexOf('.') + 1);
        int dollar = simple.indexOf('$');
        if (dollar > 0) {
            simple = simple.substring(0, dollar);
        }
        String m = e.getMethodName();
        if (m.startsWith("lambda" + (char) 36)) {
            int from = m.indexOf((char) 36) + 1;
            int to = m.indexOf((char) 36, from);
            m = to > from ? m.substring(from, to) : m.substring(from);
        }
        if ((m.startsWith("m_") || m.startsWith("f_")) && m.length() > 3 && m.endsWith("_")) {
            return simple + " code";
        }
        return simple + "." + m;
    }
}
