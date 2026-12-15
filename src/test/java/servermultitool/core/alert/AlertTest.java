package servermultitool.core.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AlertTest {
    @Test
    void nullOptionalPartsBecomeEmpty() {
        Alert a = new Alert("m", Severity.INFO, "t", null, null, null, null, "k");
        assertEquals("", a.body());
        assertEquals(Optional.empty(), a.location());
        assertEquals(List.of(), a.fixes());
        assertEquals(Optional.empty(), a.reportFile());
    }

    @Test
    void nullSeverityIsAProgrammingError() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new Alert("m", null, "t", "b", Optional.empty(), List.of(), Optional.empty(), "k"));
        assertTrue(e.getMessage().contains("severity"), e.getMessage());
    }

    @Test
    void blankRequiredFieldsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new Alert(" ", Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty(), "k"));
        assertThrows(IllegalArgumentException.class,
                () -> new Alert(null, Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty(), "k"));
        assertThrows(IllegalArgumentException.class,
                () -> new Alert("m", Severity.INFO, "", "b", Optional.empty(), List.of(), Optional.empty(), "k"));
        assertThrows(IllegalArgumentException.class,
                () -> new Alert("m", Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty(), null));
    }

    @Test
    void fixesAreCopied() {
        List<SuggestedFix> fixes = new ArrayList<>(List.of(new SuggestedFix("a")));
        Alert a = new Alert("m", Severity.INFO, "t", "b", Optional.empty(), fixes, Optional.empty(), "k");
        fixes.add(new SuggestedFix("b"));
        assertEquals(1, a.fixes().size());
        assertThrows(UnsupportedOperationException.class, () -> a.fixes().add(new SuggestedFix("c")));
    }

    @Test
    void oldConstructorHasNoEvent() {
        Alert a = new Alert("m", Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty(), "k");
        assertEquals(Optional.empty(), a.event());
        assertEquals(java.util.Map.of(), a.values());
        Alert n = new Alert("m", Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty(), "k", null, null);
        assertEquals(Optional.empty(), n.event());
        assertEquals(java.util.Map.of(), n.values());
        java.util.Map<String, String> src = new java.util.HashMap<>(java.util.Map.of("mod", "x"));
        Alert c = new Alert("m", Severity.INFO, "t", "b", Optional.empty(), List.of(), Optional.empty(), "k",
                Optional.of(AlertEvent.CRASH), src);
        src.put("cause", "y");
        assertEquals(java.util.Map.of("mod", "x"), c.values());
        assertThrows(UnsupportedOperationException.class, () -> c.values().put("a", "b"));
    }

    @Test
    void everyEventIsProducedSomewhere() {
        servermultitool.core.text.Texts t = servermultitool.core.text.Texts.loadDefault();
        servermultitool.core.crash.ModGuess g = new servermultitool.core.crash.ModGuess("examplemachines",
                servermultitool.core.crash.CrashConfidence.LIKELY, List.of(),
                List.of(new StackTraceElement("com.example.Grinder", "tick", "G.java", 1)));
        servermultitool.core.crash.FreezeFindings ff = new servermultitool.core.crash.FreezeFindings(g, "Grinder.tick",
                Optional.of("overworld 1 2 3"), Optional.of("Alex"), 20_000);
        servermultitool.core.crash.CrashNote crash = new servermultitool.core.crash.CrashNote(1L, "CRASH", g,
                Optional.of("overworld 1 2 3"), Optional.empty(), false);
        servermultitool.core.crash.CrashNote sent = new servermultitool.core.crash.CrashNote(1L, "CRASH", g,
                Optional.empty(), Optional.empty(), true);
        servermultitool.core.crash.CrashNote dog = new servermultitool.core.crash.CrashNote(1L, "WATCHDOG", g,
                Optional.empty(), Optional.empty(), false);
        servermultitool.core.crash.CrashNote frz = new servermultitool.core.crash.CrashNote(1L, "FREEZE", g,
                Optional.empty(), Optional.empty(), false);
        servermultitool.core.lag.Subject sub = new servermultitool.core.lag.Subject(
                servermultitool.core.lag.Subject.Kind.BLOCK_ENTITY, "minecraft:hopper", "minecraft", "minecraft:overworld", 1, 2, 3);
        servermultitool.core.lag.Findings f = new servermultitool.core.lag.Findings(List.of(
                new servermultitool.core.lag.Suspect(sub, 40, servermultitool.core.lag.Confidence.HIGH, List.of(), List.of(),
                        Optional.empty(), List.of())), false, java.util.Set.of(), java.util.Set.of(), 80);
        java.util.function.Function<servermultitool.core.lag.Suspect, List<SuggestedFix>> noFix = s -> List.of();
        List<Alert> all = new ArrayList<>(List.of(
                new Alert("core", Severity.WARNING, "t", "b", Optional.empty(), List.of(), Optional.empty(), "k",
                        Optional.of(AlertEvent.TEST), java.util.Map.of()),
                servermultitool.core.crash.CrashReportText.quickCrashAlert(t, g, Optional.empty(), 0, 7, false, 0),
                servermultitool.core.crash.CrashReportText.quickCrashAlert(t, g, Optional.empty(), 0, 7, true, 60),
                servermultitool.core.crash.CrashReportText.freezeAlert(t, new servermultitool.core.crash.FreezeEvent(
                        servermultitool.core.crash.FreezeEvent.Kind.FROZEN, 20_000), ff, 0, 7),
                servermultitool.core.crash.CrashReportText.freezeAlert(t, new servermultitool.core.crash.FreezeEvent(
                        servermultitool.core.crash.FreezeEvent.Kind.STILL_FROZEN, 20_000), ff, 0, 7),
                servermultitool.core.crash.CrashReportText.freezeAlert(t, new servermultitool.core.crash.FreezeEvent(
                        servermultitool.core.crash.FreezeEvent.Kind.RECOVERED, 20_000), ff, 0, 7)));
        for (var entry : new Object[][] {
                {servermultitool.core.crash.StartupVerdict.Kind.CRASH, crash},
                {servermultitool.core.crash.StartupVerdict.Kind.CRASH, sent},
                {servermultitool.core.crash.StartupVerdict.Kind.FREEZE_KILLED, frz},
                {servermultitool.core.crash.StartupVerdict.Kind.CRASH, dog},
                {servermultitool.core.crash.StartupVerdict.Kind.HARD_KILL_SIGNS, null},
                {servermultitool.core.crash.StartupVerdict.Kind.HARD_KILL_QUIET, null},
                {servermultitool.core.crash.StartupVerdict.Kind.CLEAN, null}}) {
            all.add(servermultitool.core.crash.CrashReportText.startupAlert(t,
                    (servermultitool.core.crash.StartupVerdict.Kind) entry[0],
                    Optional.ofNullable((servermultitool.core.crash.CrashNote) entry[1]), Optional.empty(), 0, 7, "r.txt",
                    List.of(servermultitool.core.crash.CrashSigns.Reason.FREEZE_RECORDED)));
        }
        for (servermultitool.core.lag.LagTrigger.Reason r : servermultitool.core.lag.LagTrigger.Reason.values()) {
            all.add(servermultitool.core.lag.LagReport.alert(t, r, Severity.WARNING, f, Optional.empty(),
                    Optional.of("lag.txt"), noFix));
        }
        all.add(servermultitool.core.lag.LagReport.alert(t, servermultitool.core.lag.LagTrigger.Reason.MANUAL,
                Severity.INFO, f, Optional.empty(), Optional.of("lag.txt"), noFix));
        all.add(servermultitool.core.blocklog.RollbackAlerts.alert(t, false, "Admin", 3, "player:Steve time:1h", true,
                1, Optional.empty()));
        java.util.Set<AlertEvent> produced = java.util.EnumSet.noneOf(AlertEvent.class);
        for (Alert a : all) {
            AlertEvent e = a.event().orElseThrow(() -> new AssertionError("no event: " + a.title()));
            produced.add(e);
            assertTrue(e.placeholders().containsAll(a.values().keySet()),
                    e + " has values outside its placeholders: " + a.values().keySet());
        }
        assertEquals(java.util.EnumSet.allOf(AlertEvent.class), produced);
    }
}
