package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.crash.CrashConfidence;
import servermultitool.core.crash.CrashNote;
import servermultitool.core.crash.CrashReportText;
import servermultitool.core.crash.ModGuess;
import servermultitool.core.crash.QuickCrashCore;
import servermultitool.core.crash.StartupVerdict;
import servermultitool.core.text.Texts;

class AlertTestCommandLogicTest {
    private static final Texts T = Texts.loadDefault();

    @Test
    void sampleUsesEventSeverityAndSampleValues() {
        Alert crash = AlertSamples.sampleAlert(AlertEvent.CRASH, T);
        assertEquals(Severity.CRITICAL, crash.severity());
        assertEquals("crash_detective", crash.moduleId());
        assertEquals(AlertEvent.CRASH.sampleValues(), crash.values());
        assertEquals(Optional.of(AlertEvent.CRASH), crash.event());
        assertEquals("Test: crash", crash.title());
        assertEquals("Sample of the crash message with made-up details.", crash.body());
        assertEquals("test:crash", crash.dedupeKey());
        assertTrue(crash.location().isEmpty());
        assertTrue(crash.fixes().isEmpty());
        assertTrue(crash.reportFile().isEmpty());

        assertEquals(Severity.WARNING, AlertSamples.sampleAlert(AlertEvent.RECOVERED, T).severity());
        assertEquals(Severity.WARNING, AlertSamples.sampleAlert(AlertEvent.LAG_TREND, T).severity());
        assertEquals(Severity.INFO, AlertSamples.sampleAlert(AlertEvent.LAG_HEALTHY, T).severity());
        assertEquals(Severity.INFO, AlertSamples.sampleAlert(AlertEvent.STARTUP_CLEAN, T).severity());
        assertEquals(Severity.WARNING, AlertSamples.sampleAlert(AlertEvent.STARTUP_HARD_KILL_SIGNS, T).severity());
        assertEquals(Severity.CRITICAL, AlertSamples.sampleAlert(AlertEvent.STILL_FROZEN, T).severity());
    }

    @Test
    void sampleSeverityMatchesTheRealStartupAlerts() {
        ModGuess guess = new ModGuess("examplemod", CrashConfidence.LIKELY, List.of(), List.of());
        List<Optional<CrashNote>> notes = new ArrayList<>();
        notes.add(Optional.empty());
        for (String kind : List.of("CRASH", QuickCrashCore.KIND_WATCHDOG)) {
            for (boolean sent : new boolean[] {false, true}) {
                notes.add(Optional.of(new CrashNote(1L, kind, guess, Optional.empty(), Optional.empty(), sent)));
            }
        }
        Set<AlertEvent> seen = EnumSet.noneOf(AlertEvent.class);
        for (StartupVerdict.Kind k : StartupVerdict.Kind.values()) {
            for (Optional<CrashNote> note : notes) {
                Alert real = CrashReportText.startupAlert(T, k, note, Optional.empty(), 0, "r.txt");
                AlertEvent e = real.event().orElseThrow();
                seen.add(e);
                assertEquals(real.severity(), AlertSamples.sampleAlert(e, T).severity(), e.id());
            }
        }
        assertTrue(seen.containsAll(List.of(AlertEvent.STARTUP_CRASH, AlertEvent.STARTUP_CRASH_DETAILS,
                AlertEvent.STARTUP_FREEZE_KILLED, AlertEvent.STARTUP_WATCHDOG, AlertEvent.STARTUP_HARD_KILL_SIGNS,
                AlertEvent.STARTUP_HARD_KILL_QUIET, AlertEvent.STARTUP_CLEAN)), seen.toString());
    }

    @Test
    void everyEventHasASample() {
        for (AlertEvent e : AlertEvent.values()) {
            Alert a = AlertSamples.sampleAlert(e, T);
            assertEquals(e.moduleId(), a.moduleId());
            assertEquals(e.placeholders().size(), a.values().size(), e.id());
            a.values().forEach((k, v) -> assertFalse(v == null || v.isBlank(), e.id() + " " + k));
            assertTrue(a.title().contains(e.id()));
        }
    }
}
