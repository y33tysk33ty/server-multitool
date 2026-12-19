package servermultitool.core.crash;

import servermultitool.core.config.SectionReader;

/** Crash Detective settings, read from the root of {@code crash-detective.json}. */
public record CrashSettings(
        int freezeSeconds,
        int stillFrozenSeconds,
        int snapshotIntervalSeconds,
        int crashFlushSeconds,
        int repeatWindowDays,
        int memoryFullPercent,
        double crashSignMspt) {

    public static final CrashSettings DEFAULTS = new CrashSettings(15, 60, 60, 3, 7, 90, 50.0);

    public static CrashSettings read(SectionReader r) {
        CrashSettings d = DEFAULTS;
        int freeze = r.intKey("freezeSeconds", d.freezeSeconds, 5, 600, "5-600",
                "Seconds without a finished tick before the server counts as frozen and staff are alerted.");
        int stillFrozen = r.intKey("stillFrozenSeconds", d.stillFrozenSeconds, 10, 3600, "10-3600",
                "Seconds into a freeze before the \"still frozen\" alert (or at half the server's watchdog\n"
                        + "limit, if that comes sooner).");
        int snapshot = r.intKey("snapshotIntervalSeconds", d.snapshotIntervalSeconds, 10, 3600, "10-3600",
                "Seconds between saved health snapshots, used to explain a crash afterwards.");
        int flush = r.intKey("crashFlushSeconds", d.crashFlushSeconds, 0, 10, "0-10",
                "Seconds a crash may delay shutdown to save its note and send the alert. 0 = do not wait.");
        int window = r.intKey("repeatWindowDays", d.repeatWindowDays, 1, 90, "1-90",
                "Days within which the same crash or freeze counts as a repeat (\"3 crashes like this in 7 days\").");
        int memory = r.intKey("memoryFullPercent", d.memoryFullPercent, 50, 100, "50-100",
                "Percent of the maximum memory that counts as a crash sign after the server was killed.");
        double mspt = r.doubleKey("crashSignMspt", d.crashSignMspt, 1.0, 10000.0, "1.0-10000.0",
                "Last tick time in milliseconds that counts as a crash sign after the server was killed.");
        return new CrashSettings(freeze, stillFrozen, snapshot, flush, window, memory, mspt);
    }
}
