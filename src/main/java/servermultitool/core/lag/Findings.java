package servermultitool.core.lag;

import java.util.List;
import java.util.Set;

/**
 * The result of one investigation: ranked suspects (largest share first), whether the lag is spread out with no
 * clear culprit, memory findings, kinds that could not be measured, how much of the tick time was measured, and how many
 * smaller measured things were left out of the list (under 1 % each, or past the list's length).
 */
public record Findings(
        List<Suspect> suspects,
        boolean spreadOut,
        Set<MemoryFinding> memory,
        Set<Subject.Kind> notMeasured,
        Set<Subject.Kind> unconfirmed,
        Set<Subject.Kind> nothingTicking,
        double measuredSharePercent,
        int notShown) {

    public Findings {
        suspects = List.copyOf(suspects);
        memory = Set.copyOf(memory);
        notMeasured = Set.copyOf(notMeasured);
        unconfirmed = Set.copyOf(unconfirmed);
        nothingTicking = Set.copyOf(nothingTicking);
    }

    /**
     * {@code notMeasured}: the measurement could not be taken (hook missing). {@code unconfirmed}: nothing of the kind
     * was seen ticking and its hook has never been seen to work. {@code nothingTicking}: nothing of the kind was
     * ticking and its hook is known to work.
     */
    public Findings(List<Suspect> suspects, boolean spreadOut, Set<MemoryFinding> memory, Set<Subject.Kind> notMeasured,
                    double measuredSharePercent, int notShown) {
        this(suspects, spreadOut, memory, notMeasured, Set.of(), Set.of(), measuredSharePercent, notShown);
    }

    /** Findings that left nothing out of the list. */
    public Findings(List<Suspect> suspects, boolean spreadOut, Set<MemoryFinding> memory, Set<Subject.Kind> notMeasured,
                    double measuredSharePercent) {
        this(suspects, spreadOut, memory, notMeasured, measuredSharePercent, 0);
    }
}
