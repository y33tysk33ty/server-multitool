package servermultitool.mc.crash;

import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertService;
import servermultitool.core.alert.Channel;
import servermultitool.core.crash.CrashFiles;
import servermultitool.core.crash.CrashFingerprint;
import servermultitool.core.crash.CrashHistory;
import servermultitool.core.crash.CrashLogs;
import servermultitool.core.crash.CrashNote;
import servermultitool.core.crash.CrashReportText;
import servermultitool.core.crash.CrashSettings;
import servermultitool.core.crash.CrashSigns;
import servermultitool.core.crash.RollingSnapshot;
import servermultitool.core.crash.StartupVerdict;
import servermultitool.core.report.ReportStore;
import servermultitool.core.text.Texts;

/**
 * At start, before the marker is written again: works out how the last run ended, writes the full report, sends the
 * startup alert and clears the notes. Never throws: a failure logs one warning and the server starts as normal.
 * No Minecraft classes, so it runs in unit tests.
 */
final class NextStartAnalysis {
    static final int LOG_LINES = 20;
    /** A crash note without a marker still finds a vanilla report written this long before the note. */
    private static final long NOTE_SLACK_MILLIS = 60_000L;

    /** What the analysis decided, for the module and the tests. */
    record Outcome(StartupVerdict.Kind kind, Optional<String> reportName) {
    }

    private NextStartAnalysis() {
    }

    static Outcome run(Path serverDir, CrashFiles files, CrashHistory history, CrashSettings s, Texts t,
                       ReportStore reports, AlertService alerts, Consumer<String> warn) {
        try {
            return analyse(serverDir, files, history, s, t, reports, alerts);
        } catch (Throwable e) {
            try {
                warn.accept(t.get("crash.log.analysisFailed", e.getClass().getSimpleName()));
            } catch (Throwable ignored) {
                // the server starts anyway
            }
            return new Outcome(StartupVerdict.Kind.CLEAN, Optional.empty());
        }
    }

    /**
     * A clean stop: the run ended normally, so nothing it left is a crash. Clears the notes (a freeze that recovered
     * must not read as a freeze kill next time) and then the marker. Never throws.
     */
    static void cleanStop(CrashFiles files) {
        try {
            files.clearNotes();
            files.clearMarker();
        } catch (Throwable ignored) {
            // CrashFiles already warns
        }
    }

    private static Outcome analyse(Path serverDir, CrashFiles files, CrashHistory history, CrashSettings s, Texts t,
                                   ReportStore reports, AlertService alerts) {
        boolean marker = files.markerPresent();
        OptionalLong markerTime = files.markerTimeMillis();
        Optional<CrashNote> crashNote = files.readCrashNote();
        Optional<CrashNote> freezeNote = files.readFreezeNote();
        Optional<RollingSnapshot> snap = files.readSnapshot();

        OptionalLong since = markerTime.isPresent() ? markerTime
                : crashNote.map(n -> OptionalLong.of(n.timeMillis() - NOTE_SLACK_MILLIS)).orElse(OptionalLong.empty());
        Optional<String> vanilla = since.isPresent()
                ? CrashLogs.newestReportSince(serverDir.resolve("crash-reports"), since.getAsLong()) : Optional.empty();

        List<CrashSigns.Reason> reasons = CrashSigns.reasons(snap, freezeNote.isPresent(), s);
        StartupVerdict.Kind kind = StartupVerdict.decide(marker, crashNote, freezeNote, vanilla.isPresent(),
                !reasons.isEmpty());
        if (kind == StartupVerdict.Kind.CLEAN) {
            files.clearNotes();
            files.clearSnapshot();
            return new Outcome(kind, Optional.empty());
        }

        Optional<CrashNote> note = crashNote.or(() -> freezeNote);
        int repeats = 0;
        if (note.isPresent()) {
            String fpKind = note.get().cause().orElse(
                    "CRASH".equals(note.get().kind()) ? "unknown" : CrashFingerprint.FREEZE);
            repeats = history.countWithin(CrashFingerprint.of(note.get().guess(), fpKind),
                    Duration.ofDays(s.repeatWindowDays()));
        }
        CrashLogs.Tail tail = CrashLogs.readTail(serverDir.resolve("logs"), LOG_LINES, CrashLogs.MAX_READ_BYTES);
        List<String> lastLines = new java.util.ArrayList<>(tail.lines());
        if (tail.stillPacking()) {
            lastLines.add(t.get("crash.report.log.stillPacking"));
        }
        if (tail.tooBig()) {
            lastLines.add(t.get("crash.report.log.tooBig"));
        }
        String text = CrashReportText.fullReport(t, kind, note, snap, List.of(), repeats, s.repeatWindowDays(),
                lastLines, vanilla, reasons);
        Optional<String> reportName = reports.write(CrashReportText.MODULE_ID, text)
                .map(p -> p.getFileName().toString());
        Alert alert = CrashReportText.startupAlert(t, kind, note, snap, repeats, s.repeatWindowDays(),
                reportName.orElse(""), reasons);
        if (kind == StartupVerdict.Kind.HARD_KILL_QUIET) {
            alerts.sendForced(alert, EnumSet.of(Channel.LOG));
        } else {
            alerts.sendForced(alert);
        }
        files.clearNotes();
        files.clearSnapshot();
        return new Outcome(kind, reportName);
    }
}
