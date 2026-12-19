package servermultitool.core.alert;

import servermultitool.core.log.LineFile;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.stream.Collectors;

/** Appends one line per alert to a log file. May be called from any thread. */
public final class AlertLogSink implements AlertSink {
    private final Path file;
    private final Clock clock;

    public AlertLogSink(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
    }

    @Override
    public Channel channel() {
        return Channel.LOG;
    }

    @Override
    public synchronized void deliver(Alert alert) throws IOException {
        LineFile.append(file, format(alert));
    }

    private String format(Alert alert) {
        StringBuilder line = new StringBuilder();
        line.append(clock.instant()).append(" [").append(alert.severity()).append("] [")
                .append(alert.moduleId()).append("] ").append(LineFile.oneLine(alert.title()));
        if (alert.body() != null && !alert.body().isBlank()) {
            line.append(" \u2014 ").append(LineFile.oneLine(alert.body()));
        }
        alert.location().ifPresent(l -> line.append(" | at ").append(l.describe()));
        if (!alert.fixes().isEmpty()) {
            line.append(" | fix: ").append(alert.fixes().stream()
                    .map(f -> LineFile.oneLine(f.description())).collect(Collectors.joining("; ")));
        }
        alert.reportFile().ifPresent(r -> line.append(" | report: ").append(r));
        return line.toString();
    }
}
