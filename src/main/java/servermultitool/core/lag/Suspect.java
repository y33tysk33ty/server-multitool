package servermultitool.core.lag;

import java.util.List;
import java.util.Optional;
import servermultitool.core.lag.fix.FixKind;

/**
 * One likely source of lag. Players appear only as "nearby" or "last interacted", never as the cause.
 */
public record Suspect(
        Subject subject,
        double sharePercent,
        Confidence confidence,
        List<Growth> relatedGrowth,
        List<String> playersNearby,
        Optional<String> lastInteractor,
        List<FixKind> fixes) {

    public Suspect {
        relatedGrowth = List.copyOf(relatedGrowth);
        playersNearby = List.copyOf(playersNearby);
        fixes = List.copyOf(fixes);
    }

    public Suspect withFixes(List<FixKind> newFixes) {
        return new Suspect(subject, sharePercent, confidence, relatedGrowth, playersNearby, lastInteractor, newFixes);
    }
}
