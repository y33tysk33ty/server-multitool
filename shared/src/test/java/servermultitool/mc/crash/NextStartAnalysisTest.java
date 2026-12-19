package servermultitool.mc.crash;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertDeduper;
import servermultitool.core.alert.AlertService;
import servermultitool.core.alert.AlertSink;
import servermultitool.core.alert.Channel;
import servermultitool.core.alert.ChannelSettings;
import servermultitool.core.alert.Severity;
import servermultitool.core.crash.CrashConfidence;
import servermultitool.core.crash.CrashFiles;
import servermultitool.core.crash.CrashFingerprint;
import servermultitool.core.crash.CrashHistory;
import servermultitool.core.crash.CrashNote;
import servermultitool.core.crash.CrashSettings;
import servermultitool.core.crash.ModGuess;
import servermultitool.core.crash.RollingSnapshot;
import servermultitool.core.crash.StartupVerdict;
import servermultitool.core.report.ReportStore;
import servermultitool.core.text.Texts;

class NextStartAnalysisTest {
    private static final Texts T = Texts.loadDefault();
    private static final ModGuess GUESS = new ModGuess("examplemachines", CrashConfidence.LIKELY, List.of(),
            List.of(new StackTraceElement("com.example.Grinder", "tick", null, -1)));

    @TempDir Path server;
    private final List<String> warnings = new ArrayList<>();
    private final List<String> delivered = new ArrayList<>();
    private CrashFiles files;
    private CrashHistory history;
    private ReportStore reports;
    private AlertService alerts;

    private AlertSink sink(Channel c) {
        return new AlertSink() {
            @Override
            public Channel channel() {
                return c;
            }

            @Override
            public void deliver(Alert alert) {
                delivered.add(c + ":" + alert.severity() + ":" + alert.title());
            }
        };
    }

    @BeforeEach
    void setUp() {
        Path dir = server.resolve("servermultitool").resolve("crash");
        files = new CrashFiles(dir, servermultitool.core.text.Texts.loadDefault(), warnings::add);
        history = CrashHistory.load(dir.resolve("history.tsv"), Clock.systemUTC(),
                servermultitool.core.text.Texts.loadDefault(), warnings::add);
        reports = new ReportStore(server.resolve("servermultitool").resolve("reports"), Clock.systemUTC(), 100,
                Duration.ofDays(30), warnings::add);
        Map<Channel, ChannelSettings> ch = new EnumMap<>(Channel.class);
        for (Channel c : Channel.values()) {
            ch.put(c, new ChannelSettings(true, Severity.INFO, Map.of()));
        }
        alerts = new AlertService(ch, List.of(sink(Channel.LOG), sink(Channel.DISCORD)),
                new AlertDeduper(Clock.systemUTC(), Duration.ofMinutes(5)), warnings::add);
    }

    private NextStartAnalysis.Outcome run() {
        return NextStartAnalysis.run(server, files, history, CrashSettings.DEFAULTS, T, reports, alerts,
                warnings::add);
    }

    private String report(NextStartAnalysis.Outcome o) {
        return reports.read(o.reportName().orElseThrow()).orElseThrow();
    }

    @Test
    void cleanStartDoesNothing() {
        NextStartAnalysis.Outcome o = run();
        assertEquals(StartupVerdict.Kind.CLEAN, o.kind());
        assertEquals(Optional.empty(), o.reportName());
        assertTrue(delivered.isEmpty());
    }

    @Test
    void crashNoteGivesReportAlertAndIsCleared() throws IOException {
        files.writeMarker();
        CrashNote n = new CrashNote(System.currentTimeMillis(), "CRASH", GUESS, Optional.of("Overworld 1/2/3"),
                Optional.empty(), false, Optional.of("java.lang.IllegalStateException"));
        files.writeCrashNote(n);
        history.record(CrashFingerprint.of(GUESS, "java.lang.IllegalStateException"));
        history.record(CrashFingerprint.of(GUESS, "java.lang.IllegalStateException"));
        Path logs = Files.createDirectories(server.resolve("logs"));
        Files.writeString(logs.resolve("2026-12-07-1.log"), "first\nlast words\n");
        NextStartAnalysis.Outcome o = run();
        assertEquals(StartupVerdict.Kind.CRASH, o.kind());
        String r = report(o);
        assertTrue(r.contains("examplemachines"), r);
        assertTrue(r.contains("2nd crash like this"), r);
        assertTrue(r.contains("last words"), r);
        assertEquals(List.of("LOG:CRITICAL:Server crashed on its last run",
                "DISCORD:CRITICAL:Server crashed on its last run"), delivered);
        assertEquals(Optional.empty(), files.readCrashNote());
    }

    @Test
    void vanillaReportSinceMarkerIsNamed() throws IOException {
        files.writeMarker();
        Path dir = Files.createDirectories(server.resolve("crash-reports"));
        Path rep = Files.writeString(dir.resolve("crash-2026-12-07_10.00.00-server.txt"), "x");
        Files.setLastModifiedTime(rep, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
        NextStartAnalysis.Outcome o = run();
        assertEquals(StartupVerdict.Kind.CRASH, o.kind());
        assertTrue(report(o).contains("crash-2026-12-07_10.00.00-server.txt"));
    }

    @Test
    void quietHardKillGoesToTheLogOnly() {
        files.writeMarker();
        files.writeSnapshot(new RollingSnapshot(System.currentTimeMillis(), 20, 10, 1, 100, List.of(),
                Optional.empty(), 60));
        NextStartAnalysis.Outcome o = run();
        assertEquals(StartupVerdict.Kind.HARD_KILL_QUIET, o.kind());
        assertTrue(o.reportName().isPresent());
        assertEquals(1, delivered.size());
        assertTrue(delivered.get(0).startsWith("LOG:INFO:"), delivered.toString());
        assertEquals(Optional.empty(), files.readSnapshot());
    }

    @Test
    void hardKillWithSignsAlertsEverywhereAndListsThem() {
        files.writeMarker();
        files.writeSnapshot(new RollingSnapshot(System.currentTimeMillis(), 5, 180, 95, 100, List.of(),
                Optional.empty(), 60));
        NextStartAnalysis.Outcome o = run();
        assertEquals(StartupVerdict.Kind.HARD_KILL_SIGNS, o.kind());
        assertEquals(2, delivered.size());
        String r = report(o);
        assertTrue(r.contains("memory was 95% full") && r.contains("180 ms"), r);
    }

    @Test
    void cleanStopAfterARecordedFreezeGivesACleanStart() {
        files.writeMarker();
        files.writeFreezeNote(new CrashNote(System.currentTimeMillis(), "FREEZE", GUESS, Optional.empty(),
                Optional.empty(), true, Optional.of(CrashFingerprint.FREEZE)));
        // the server froze, recovered, and was then stopped cleanly
        NextStartAnalysis.cleanStop(files);
        NextStartAnalysis.Outcome o = run();
        assertEquals(StartupVerdict.Kind.CLEAN, o.kind());
        assertTrue(delivered.isEmpty(), delivered.toString());
    }

    @Test
    void failureWarnsOnceAndNeverThrows() {
        files.writeMarker();
        AlertService broken = null; // any use throws
        List<String> warns = new ArrayList<>();
        assertDoesNotThrow(() -> NextStartAnalysis.run(server, files, history, CrashSettings.DEFAULTS, T, reports,
                broken, warns::add));
        assertEquals(1, warns.size());
        assertTrue(warns.get(0).contains("starts as normal"), warns.get(0));
        assertFalse(warns.get(0).contains(server.toString()));
    }
}
