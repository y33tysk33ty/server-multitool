package servermultitool.core.log;

import servermultitool.core.alert.Location;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;
import java.util.function.Consumer;

/** Records staff actions. Never throws; warns once per outage. */
public final class ActionLog {
    private final Path file;
    private final Clock clock;
    private final Consumer<String> warn;
    private boolean failing;

    public ActionLog(Path file, Clock clock, Consumer<String> warn) {
        this.file = file;
        this.clock = clock;
        this.warn = warn;
    }

    public synchronized void record(String actor, String action, Optional<Location> where, String details) {
        try {
            StringBuilder line = new StringBuilder();
            line.append(clock.instant()).append(' ').append(LineFile.oneLine(String.valueOf(actor)))
                    .append(' ').append(LineFile.oneLine(String.valueOf(action)));
            where.ifPresent(l -> line.append(" at ").append(l.describe()));
            line.append(" \u2014 ").append(LineFile.oneLine(String.valueOf(details)));
            LineFile.append(file, line.toString());
            failing = false;
        } catch (IOException | RuntimeException e) {
            if (!failing) {
                failing = true;
                warn.accept("Could not write action log " + file.getFileName() + ": " + e.getClass().getSimpleName());
            }
        }
    }
}
