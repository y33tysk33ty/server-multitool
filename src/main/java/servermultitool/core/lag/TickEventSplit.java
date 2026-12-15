package servermultitool.core.lag;

import java.util.LinkedHashMap;
import java.util.Map;

/** Splits the Forge tick-event time over mods by their share of the stack samples taken inside tick events. */
public final class TickEventSplit {
    private TickEventSplit() {
    }

    /** The subject that holds tick-event time no mod could be blamed for. */
    public static Subject unsplitSubject() {
        return new Subject(Subject.Kind.MOD_HANDLER, SuspectRanker.UNSPLIT_ID, "", "", 0, 0, 0);
    }

    /**
     * One MOD_HANDLER subject per mod, plus the "not split" subject for unattributed samples (or for everything when
     * there are no samples). The nanos always add up to {@code tickEventNanos}; rounding leftovers go to the
     * largest share.
     */
    public static Map<Subject, Long> split(long tickEventNanos, Map<String, Integer> samplesPerMod,
            int unattributedSamples) {
        Map<Subject, Long> out = new LinkedHashMap<>();
        if (tickEventNanos <= 0) {
            return out;
        }
        long total = unattributedSamples;
        for (int n : samplesPerMod.values()) {
            total += n;
        }
        if (total <= 0) {
            out.put(unsplitSubject(), tickEventNanos);
            return out;
        }
        Subject largest = null;
        long largestSamples = -1;
        long assigned = 0;
        for (Map.Entry<String, Integer> e : samplesPerMod.entrySet()) {
            if (e.getValue() <= 0) {
                continue;
            }
            Subject s = new Subject(Subject.Kind.MOD_HANDLER, e.getKey(), e.getKey(), "", 0, 0, 0);
            long nanos = (long) ((double) tickEventNanos * e.getValue() / total);
            out.put(s, nanos);
            assigned += nanos;
            if (e.getValue() > largestSamples) {
                largestSamples = e.getValue();
                largest = s;
            }
        }
        if (unattributedSamples > 0) {
            Subject s = unsplitSubject();
            long nanos = (long) ((double) tickEventNanos * unattributedSamples / total);
            out.put(s, nanos);
            assigned += nanos;
            if (unattributedSamples > largestSamples) {
                largest = s;
            }
        }
        if (largest != null) {
            out.merge(largest, tickEventNanos - assigned, Long::sum);
        }
        out.values().removeIf(n -> n <= 0);
        return out;
    }
}
