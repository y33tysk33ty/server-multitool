package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.alert.Severity;

class SeverityRuleTest {
    private static final LagSettings D = LagSettings.defaults();

    private static Findings top(double share) {
        Subject s = new Subject(Subject.Kind.BLOCK_ENTITY, "a:b", "a", "d", 0, 0, 0);
        Suspect suspect = new Suspect(s, share, Confidence.HIGH, List.of(), List.of(), Optional.empty(), List.of());
        return new Findings(List.of(suspect), false, Set.of(), Set.of(), share);
    }

    @Test
    void sustainedLowTpsIsCritical() {
        assertEquals(Severity.CRITICAL, SeverityRule.of(LagTrigger.Reason.SUSTAINED, 12.0, 80, top(20), D));
    }

    @Test
    void trendIsWarning() {
        assertEquals(Severity.WARNING, SeverityRule.of(LagTrigger.Reason.TREND, 17.0, 60, top(20), D));
    }

    @Test
    void bigShareIsCritical() {
        assertEquals(Severity.CRITICAL, SeverityRule.of(LagTrigger.Reason.TREND, 17.0, 60, top(45), D));
    }

    @Test
    void sustainedAtOkTpsIsWarningAndNoSuspectsIsSafe() {
        assertEquals(Severity.WARNING, SeverityRule.of(LagTrigger.Reason.SUSTAINED, 16.0, 60, top(20), D));
        Findings none = new Findings(List.of(), true, Set.of(), Set.of(), 0);
        assertEquals(Severity.WARNING, SeverityRule.of(LagTrigger.Reason.MANUAL, 10.0, 100, none, D));
    }

    @Test
    void manualCheckOnAHealthyServerIsInfoEvenWithABigShare() {
        // the idle NeoForge check: chickens at 10.8 % (or anything over the critical share) of an almost empty tick
        assertEquals(Severity.INFO, SeverityRule.of(LagTrigger.Reason.MANUAL, 20.0, 1.6, top(10.8), D));
        assertEquals(Severity.INFO, SeverityRule.of(LagTrigger.Reason.MANUAL, 20.0, 7.0, top(45), D));
        assertEquals(Severity.INFO, SeverityRule.of(LagTrigger.Reason.MANUAL, 20.0, 24.9, top(45), D));
    }

    @Test
    void manualCheckFromHalfTheSustainedThresholdUsesTheNormalRules() {
        assertEquals(Severity.CRITICAL, SeverityRule.of(LagTrigger.Reason.MANUAL, 20.0, 25.0, top(45), D));
        assertEquals(Severity.WARNING, SeverityRule.of(LagTrigger.Reason.MANUAL, 20.0, 30.0, top(20), D));
    }

    @Test
    void automaticReasonsAreNeverInfo() {
        assertEquals(Severity.WARNING, SeverityRule.of(LagTrigger.Reason.TREND, 20.0, 5.0, top(5), D));
        assertEquals(Severity.CRITICAL, SeverityRule.of(LagTrigger.Reason.SUSTAINED, 20.0, 5.0, top(45), D));
    }
}
