package servermultitool.core.crash;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Severity;
import servermultitool.core.text.Ago;
import servermultitool.core.text.ModLabel;
import servermultitool.core.text.Texts;

/**
 * Staff-facing wording for crashes, freezes and hard kills. Every string comes from {@code Texts}; players are only
 * ever "nearby (not blamed)". Alert bodies stay under {@link #MAX_BODY} characters (Discord limit); the full report
 * has no limit. No webhook or setting value is ever read here.
 */
public final class CrashReportText {
    public static final String MODULE_ID = "crash_detective";
    static final int MAX_BODY = 1800;
    private static final int MAX_PART = 200;
    private static final int MAX_NEARBY = 10;
    private static final int MAX_LOG_LINES = 30;
    private static final int MAX_LOG_LINE = 300;

    private CrashReportText() {
    }

    // ---- alerts ----

    /**
     * The short critical alert sent while the server is going down.
     *
     * @param repeatWindowDays {@code CrashSettings.repeatWindowDays} (added to the brief's signature)
     * @param watchdogSeconds  seconds the stuck tick ran (only used when {@code watchdog}; added to the signature)
     */
    public static Alert quickCrashAlert(Texts t, ModGuess g, Optional<String> where, int repeatCount,
                                        int repeatWindowDays, boolean watchdog, long watchdogSeconds) {
        String title = watchdog ? t.get("crash.alert.title.watchdog", watchdogSeconds) : t.get("crash.alert.title.crash");
        List<String> parts = new ArrayList<>();
        Map<String, String> values = new LinkedHashMap<>();
        if (watchdog) {
            values.put("seconds", Long.toString(watchdogSeconds));
        }
        if (g != null && knownMod(g.modId())) {
            values.put("mod", modLabel(t, g.modId()));
        }
        String cause = causeSentence(t, g);
        parts.add(cause);
        if (!watchdog) { // the watchdog event words it as "stuck" instead
            values.put("cause", cause);
        }
        if (watchdog) {
            Optional<String> stuck = stuckLine(t, g);
            stuck.ifPresent(parts::add);
            stuck.ifPresent(v -> values.put("stuck", v));
        }
        clean(where).ifPresent(w -> {
            parts.add(t.get("crash.alert.where", clip(w)));
            values.put("where", clip(w));
        });
        // a watchdog stop counts a freeze fingerprint, so its count is a freeze count
        Optional<String> repeats = repeatLine(t, watchdog ? "crash.alert.repeat.freeze" : "crash.alert.repeat.crash",
                repeatCount, repeatWindowDays);
        repeats.ifPresent(parts::add);
        repeats.ifPresent(v -> values.put("repeats", v));
        parts.add(t.get("crash.alert.fullReportLater"));
        String kind = watchdog ? "watchdog" : "crash";
        return alert(Severity.CRITICAL, title, String.join(" ", parts), Optional.empty(), key(kind, g),
                watchdog ? AlertEvent.WATCHDOG : AlertEvent.CRASH, values);
    }

    public static Alert freezeAlert(Texts t, FreezeEvent e, FreezeFindings f, int repeatCount, int repeatWindowDays) {
        long secs = Math.max(0, e.frozenMillis()) / 1000;
        FreezeEvent.Kind k = e.kind();
        String titleKey;
        Severity sev;
        String kindKey;
        switch (k) {
            case STILL_FROZEN -> {
                titleKey = "crash.freeze.title.stillFrozen";
                sev = Severity.CRITICAL;
                kindKey = "freeze-still";
            }
            case RECOVERED -> {
                titleKey = "crash.freeze.title.recovered";
                sev = Severity.WARNING;
                kindKey = "freeze-recovered";
            }
            default -> {
                titleKey = "crash.freeze.title.frozen";
                sev = Severity.CRITICAL;
                kindKey = "freeze";
            }
        }
        List<String> parts = new ArrayList<>();
        Map<String, String> values = new LinkedHashMap<>();
        values.put("seconds", Long.toString(secs));
        if (k == FreezeEvent.Kind.RECOVERED) {
            parts.add(t.get("crash.freeze.recoveredBody"));
            if (anythingKnown(f)) { // past tense; nothing at all when nothing is known
                String stuck = stuckSentence(t, f, "crash.freeze.wasStuck", false);
                parts.add(stuck);
                values.put("stuck", stuck);
            }
        } else {
            parts.add(stuckSentence(t, f, "crash.freeze.stuck", true));
            // the same sentence without the restart advice, which is a separate sentence in the built-in text
            values.put("stuck", stuckSentence(t, f, "crash.freeze.stuck", false));
            clean(f.nearbyPlayer()).ifPresent(p -> values.put("player", clip(p)));
        }
        if (k != FreezeEvent.Kind.RECOVERED) {
            Optional<String> repeats = repeatLine(t, "crash.alert.repeat.freeze", repeatCount, repeatWindowDays);
            repeats.ifPresent(parts::add);
            repeats.ifPresent(v -> values.put("repeats", v));
        }
        AlertEvent event = switch (k) {
            case STILL_FROZEN -> AlertEvent.STILL_FROZEN;
            case RECOVERED -> AlertEvent.RECOVERED;
            default -> AlertEvent.FROZEN;
        };
        return alert(sev, t.get(titleKey, secs), String.join(" ", parts), Optional.empty(), key(kindKey, f.guess()),
                event, values);
    }

    /** Uses the default repeat window for any repeat wording; see the overload that takes the real window. */
    public static Alert startupAlert(Texts t, StartupVerdict.Kind k, Optional<CrashNote> note,
                                     Optional<RollingSnapshot> snap, int repeatCount, String reportFile) {
        return startupAlert(t, k, note, snap, repeatCount, CrashSettings.DEFAULTS.repeatWindowDays(), reportFile);
    }

    /** As the six-argument form, with the reasons that made a hard kill count as a crash. */
    public static Alert startupAlert(Texts t, StartupVerdict.Kind k, Optional<CrashNote> note,
                                     Optional<RollingSnapshot> snap, int repeatCount, int repeatWindowDays,
                                     String reportFile, List<CrashSigns.Reason> reasons) {
        return startupAlertImpl(t, k, note, snap, repeatCount, repeatWindowDays, reportFile, reasons);
    }

    /**
     * The alert sent on the next start. A hard kill with no crash signs is INFO: the caller (not this class) routes
     * INFO to the log channel only.
     */
    public static Alert startupAlert(Texts t, StartupVerdict.Kind k, Optional<CrashNote> note,
                                     Optional<RollingSnapshot> snap, int repeatCount, int repeatWindowDays,
                                     String reportFile) {
        return startupAlertImpl(t, k, note, snap, repeatCount, repeatWindowDays, reportFile, null);
    }

    private static Alert startupAlertImpl(Texts t, StartupVerdict.Kind k, Optional<CrashNote> note,
                                          Optional<RollingSnapshot> snap, int repeatCount, int repeatWindowDays,
                                          String reportFile, List<CrashSigns.Reason> reasons) {
        ModGuess guess = note.map(CrashNote::guess).orElse(null);
        // a watchdog stop counts a freeze fingerprint: word it as a freeze, not a crash
        boolean watchdog = note.map(n -> QuickCrashCore.KIND_WATCHDOG.equalsIgnoreCase(n.kind())).orElse(false);
        String file = reportFile == null ? "" : reportFile;
        String pointer = file.isBlank() ? "" : t.get("crash.alert.fullReport", clip(file));
        Optional<String> rf = file.isBlank() ? Optional.empty() : Optional.of(file);
        List<String> parts = new ArrayList<>();
        Map<String, String> values = new LinkedHashMap<>();
        AlertEvent event;
        Severity sev;
        String title;
        switch (k) {
            case CRASH, FREEZE_KILLED -> {
                boolean freeze = k == StartupVerdict.Kind.FREEZE_KILLED || watchdog;
                if (note.isPresent() && note.get().alertSent()) {
                    sev = Severity.WARNING;
                    title = t.get("crash.startup.title.crashDetails");
                    parts.add(t.get("crash.startup.body.alreadyAlerted"));
                    event = AlertEvent.STARTUP_CRASH_DETAILS;
                    modAndCause(t, guess, values);
                } else {
                    sev = Severity.CRITICAL;
                    String which = watchdog ? "watchdog" : freeze ? "freezeKilled" : "crash";
                    title = t.get("crash.startup.title." + which);
                    parts.add(t.get("crash.startup.body." + which));
                    event = watchdog ? AlertEvent.STARTUP_WATCHDOG
                            : freeze ? AlertEvent.STARTUP_FREEZE_KILLED : AlertEvent.STARTUP_CRASH;
                    if (guess != null) {
                        parts.add(causeSentence(t, guess));
                    }
                    if (freeze) {
                        stuckLine(t, guess).ifPresent(v -> values.put("stuck", v));
                    } else {
                        modAndCause(t, guess, values);
                    }
                    note.flatMap(n -> clean(n.where())).ifPresent(w -> parts.add(t.get("crash.alert.where", clip(w))));
                    repeatLine(t, freeze ? "crash.alert.repeat.freeze" : "crash.alert.repeat.crash", repeatCount,
                            repeatWindowDays).ifPresent(parts::add);
                }
            }
            case HARD_KILL_SIGNS -> {
                sev = Severity.WARNING;
                title = t.get("crash.startup.title.hardKillSigns");
                String list = signs(t, snap, reasons);
                parts.add(list.isEmpty() ? t.get("crash.startup.body.hardKillSignsNoList")
                        : t.get("crash.startup.body.hardKillSigns", list));
                event = AlertEvent.STARTUP_HARD_KILL_SIGNS;
                if (!list.isEmpty()) {
                    values.put("signs", list);
                }
            }
            case HARD_KILL_QUIET -> {
                sev = Severity.INFO;
                title = t.get("crash.startup.title.hardKillQuiet");
                parts.add(t.get("crash.startup.body.hardKillQuiet"));
                event = AlertEvent.STARTUP_HARD_KILL_QUIET;
            }
            default -> {
                sev = Severity.INFO;
                title = t.get("crash.startup.title.clean");
                parts.add(t.get("crash.startup.body.clean"));
                event = AlertEvent.STARTUP_CLEAN;
            }
        }
        if (!pointer.isEmpty()) {
            parts.add(pointer);
        }
        String kindKey = "startup-" + k.name().toLowerCase(Locale.ROOT).replace('_', '-');
        if (!file.isBlank()) {
            values.put("report", file);
        }
        return alert(sev, title, String.join(" ", parts), rf, key(kindKey, guess), event, values);
    }

    // ---- full report ----

    public static String fullReport(Texts t, StartupVerdict.Kind k, Optional<CrashNote> note,
                                    Optional<RollingSnapshot> snap, List<ActivityEntry> nearby, int repeatCount,
                                    int repeatWindowDays, List<String> lastLogLines,
                                    Optional<String> vanillaReportName) {
        return fullReport(t, k, note, snap, nearby, repeatCount, repeatWindowDays, lastLogLines, vanillaReportName, null);
    }

    /** As above, with the reasons that made a hard kill count as a crash (listed in the summary). */
    public static String fullReport(Texts t, StartupVerdict.Kind k, Optional<CrashNote> note,
                                    Optional<RollingSnapshot> snap, List<ActivityEntry> nearby, int repeatCount,
                                    int repeatWindowDays, List<String> lastLogLines,
                                    Optional<String> vanillaReportName, List<CrashSigns.Reason> reasons) {
        List<String> lines = new ArrayList<>();
        boolean watchdog = note.map(n -> QuickCrashCore.KIND_WATCHDOG.equalsIgnoreCase(n.kind())).orElse(false);
        // a watchdog stop counts a freeze fingerprint: its repeat count and stuck line are a freeze's
        boolean freeze = k == StartupVerdict.Kind.FREEZE_KILLED || watchdog;
        lines.add(t.get(switch (k) {
            case CRASH -> "crash.report.title.crash";
            case FREEZE_KILLED -> "crash.report.title.freezeKilled";
            case HARD_KILL_SIGNS, HARD_KILL_QUIET -> "crash.report.title.hardKill";
            default -> "crash.report.title.clean";
        }));
        lines.add("");
        // summary first
        lines.add(t.get(switch (k) {
            case CRASH -> watchdog ? "crash.report.summary.watchdog" : "crash.report.summary.crash";
            case FREEZE_KILLED -> "crash.report.summary.freezeKilled";
            case HARD_KILL_SIGNS -> "crash.report.summary.hardKillSigns";
            case HARD_KILL_QUIET -> "crash.report.summary.hardKillQuiet";
            default -> "crash.report.summary.clean";
        }));
        if (k == StartupVerdict.Kind.HARD_KILL_SIGNS) {
            String list = signs(t, snap, reasons);
            if (!list.isEmpty()) {
                lines.add(t.get("crash.report.summary.signs", list));
            }
        }
        Optional<ModGuess> guess = note.map(CrashNote::guess).filter(g -> knownMod(g.modId()));
        guess.ifPresent(g -> lines.add(isMinecraft(g.modId())
                ? t.get("crash.vanilla.cause", t.get(g.confidence().textKey()))
                : t.get("crash.report.summary.cause", modLabel(t, g.modId()), t.get(g.confidence().textKey()))));
        if (freeze) {
            note.flatMap(n -> stuckLine(t, n.guess())).ifPresent(lines::add);
        }
        Optional<String> where = note.flatMap(n -> clean(n.where()));
        where.ifPresent(w -> lines.add(t.get("crash.report.summary.where", w)));
        // responsible mod and runners-up
        if (note.isPresent()) {
            lines.add("");
            if (guess.isPresent() && !isMinecraft(guess.get().modId())) {
                lines.add(t.get("crash.report.mod", modLabel(t, guess.get().modId()), t.get(guess.get().confidence().textKey())));
                List<String> runners = guess.get().runnersUp().stream().filter(CrashReportText::knownMod).toList();
                if (!runners.isEmpty()) {
                    lines.add(t.get("crash.report.runnersUp", String.join(", ", runners)));
                }
            } else {
                lines.add(t.get("crash.report.noMod"));
            }
        }
        // player context (never blamed)
        Optional<Long> endTime = note.map(CrashNote::timeMillis).or(() -> snap.map(RollingSnapshot::timeMillis));
        if (!nearby.isEmpty()) {
            lines.add("");
            lines.add(t.get("crash.report.players.header", t.get("crash.nearbyNotBlamed")));
            int shown = Math.min(nearby.size(), MAX_NEARBY);
            for (int i = 0; i < shown; i++) {
                ActivityEntry e = nearby.get(i);
                String ago = endTime.map(end -> Ago.seconds(end - e.timeMillis())).orElse("?");
                lines.add(t.get("crash.report.players.line", e.playerName(),
                        e.type().name().toLowerCase(Locale.ROOT).replace('_', ' '),
                        e.x() + " " + e.y() + " " + e.z(), e.dimension(), ago));
            }
            if (nearby.size() > shown) {
                lines.add(t.get("crash.report.players.more", nearby.size() - shown));
            }
        }
        note.flatMap(CrashNote::nearbyCounts).filter(s -> !s.isBlank()).ifPresent(c -> {
            lines.add("");
            lines.add(t.get("crash.report.nearby", c));
        });
        // context
        if (snap.isPresent()) {
            RollingSnapshot s = snap.get();
            lines.add("");
            lines.add(t.get("crash.report.context.header"));
            if (!Double.isNaN(s.tps()) && !Double.isNaN(s.mspt())) { // NaN: speed unknown (Lag Detective off)
                lines.add(t.get("crash.report.context.speed", fmt(s.tps()), fmt(s.mspt())));
            }
            if (s.memMax() > 0) {
                lines.add(t.get("crash.report.context.memory", s.memUsed() >> 20, s.memMax() >> 20,
                        s.memUsed() * 100 / s.memMax()));
            }
            lines.add(s.players().isEmpty() ? t.get("crash.report.context.onlineNone")
                    : t.get("crash.report.context.online", String.join(", ", s.players())));
            lines.add(t.get("crash.report.context.uptime", s.uptimeSeconds() / 60));
            s.hotspot().filter(h -> !h.isBlank()).ifPresent(h -> lines.add(t.get("crash.report.context.hotspot", h)));
            endTime.filter(end -> !note.isEmpty() && end >= s.timeMillis())
                    .ifPresent(end -> lines.add(t.get("crash.report.context.snapshotAge", Ago.seconds(end - s.timeMillis()))));
        }
        // repeat
        Optional<String> repeat = repeatLine(t, freeze ? "crash.report.repeat.freeze" : "crash.report.repeat.crash",
                repeatCount, repeatWindowDays);
        repeat.ifPresent(r -> {
            lines.add("");
            lines.add(r);
        });
        vanillaReportName.filter(s -> !s.isBlank()).ifPresent(v -> lines.add(t.get("crash.report.vanilla", v)));
        if (lastLogLines != null && !lastLogLines.isEmpty()) {
            lines.add("");
            lines.add(t.get("crash.report.logHeader"));
            int from = Math.max(0, lastLogLines.size() - MAX_LOG_LINES);
            for (String l : lastLogLines.subList(from, lastLogLines.size())) {
                String one = l == null ? "" : l;
                lines.add(t.get("crash.report.logLine", one.length() > MAX_LOG_LINE ? one.substring(0, MAX_LOG_LINE) + "..." : one));
            }
        }
        return String.join("\n", lines) + "\n";
    }

    // ---- helpers ----

    static String ordinal(int n) {
        int mod100 = n % 100;
        String suffix;
        if (mod100 >= 11 && mod100 <= 13) {
            suffix = "th";
        } else {
            suffix = switch (n % 10) {
                case 1 -> "st";
                case 2 -> "nd";
                case 3 -> "rd";
                default -> "th";
            };
        }
        return n + suffix;
    }

    private static Optional<String> repeatLine(Texts t, String key, int count, int windowDays) {
        if (count < 2) {
            return Optional.empty();
        }
        int days = Math.max(1, windowDays);
        String span = t.get(days == 1 ? "crash.unit.day" : "crash.unit.days", days);
        return Optional.of(t.get(key, ordinal(count), span));
    }

    private static String causeSentence(Texts t, ModGuess g) {
        if (g == null || !knownMod(g.modId())) {
            return t.get("crash.alert.noCause");
        }
        if (isMinecraft(g.modId())) {
            return t.get("crash.vanilla.cause", t.get(g.confidence().textKey()));
        }
        return t.get("crash.alert.cause", modLabel(t, g.modId()), t.get(g.confidence().textKey()));
    }

    /**
     * "Stuck in X running Y." from a guess's top frame; empty without frames. The mod part is left out when no mod
     * is known, so "unknown" is never shown as a mod.
     */
    private static Optional<String> stuckLine(Texts t, ModGuess g) {
        if (g == null || g.topFrames() == null || g.topFrames().isEmpty() || g.topFrames().get(0) == null) {
            return Optional.empty();
        }
        StringBuilder sb = new StringBuilder(t.get("crash.freeze.stuck"));
        if (knownMod(g.modId())) {
            sb.append(t.get("crash.freeze.stuckIn", modLabel(t, g.modId())));
        }
        sb.append(t.get("crash.freeze.doing", clip(FreezeAnalysis.plain(g.topFrames().get(0))))).append('.');
        return Optional.of(sb.toString());
    }

    private static boolean anythingKnown(FreezeFindings f) {
        return knownMod(f.guess() == null ? null : f.guess().modId())
                || (f.doing() != null && !f.doing().isBlank())
                || clean(f.where()).isPresent() || clean(f.nearbyPlayer()).isPresent();
    }

    private static String stuckSentence(Texts t, FreezeFindings f, String leadKey, boolean restart) {
        StringBuilder sb = new StringBuilder(t.get(leadKey));
        if (knownMod(f.guess() == null ? null : f.guess().modId())) {
            sb.append(t.get("crash.freeze.stuckIn", modLabel(t, f.guess().modId())));
        }
        if (f.doing() != null && !f.doing().isBlank()) {
            sb.append(t.get("crash.freeze.doing", clip(f.doing().trim())));
        }
        clean(f.where()).ifPresent(w -> sb.append(t.get("crash.freeze.at", clip(w))));
        clean(f.nearbyPlayer()).ifPresent(p -> sb.append(t.get("crash.freeze.player", clip(p),
                t.get("crash.nearbyNotBlamed"))));
        sb.append('.');
        if (restart) {
            sb.append(' ').append(t.get("crash.freeze.restart"));
        }
        return sb.toString();
    }

    /** Only the given reasons, in plain words; empty when none are given. Never states values it does not have. */
    private static String signs(Texts t, Optional<RollingSnapshot> snap, List<CrashSigns.Reason> reasons) {
        if (reasons == null || reasons.isEmpty()) {
            return "";
        }
        List<String> out = new ArrayList<>();
        for (CrashSigns.Reason r : reasons) {
            RollingSnapshot s = snap == null ? null : snap.orElse(null);
            switch (r) {
                case MEMORY_FULL -> out.add(s != null && s.memMax() > 0
                        ? t.get("crash.sign.memory", s.memUsed() * 100 / s.memMax()) : t.get("crash.sign.memoryNoValue"));
                case FREEZE_RECORDED -> out.add(t.get("crash.sign.freeze"));
                case HEAVY_LAG -> out.add(s != null ? t.get("crash.sign.mspt", Math.round(s.mspt()))
                        : t.get("crash.sign.msptNoValue"));
            }
        }
        return String.join(t.get("crash.sign.separator"), out);
    }

    private static Alert alert(Severity sev, String title, String body, Optional<String> reportFile, String dedupeKey,
                               AlertEvent event, Map<String, String> values) {
        String b = body.length() > MAX_BODY ? body.substring(0, MAX_BODY - 3) + "..." : body;
        return new Alert(MODULE_ID, sev, title, b, Optional.empty(), List.of(), reportFile, dedupeKey,
                Optional.of(event), values);
    }

    /** The {mod} and {cause} values, when a guess is known. */
    private static void modAndCause(Texts t, ModGuess g, Map<String, String> values) {
        if (g == null) {
            return;
        }
        if (knownMod(g.modId())) {
            values.put("mod", modLabel(t, g.modId()));
        }
        values.put("cause", causeSentence(t, g));
    }

    private static String key(String kind, ModGuess g) {
        String mod = g != null && knownMod(g.modId()) ? g.modId().trim().toLowerCase(Locale.ROOT) : ModGuess.UNKNOWN;
        return "crash:" + kind + ":" + clip(mod);
    }

    private static boolean isMinecraft(String modId) {
        return modId != null && ModGuess.MINECRAFT.equalsIgnoreCase(modId.trim());
    }

    /** The mod id as staff should read it ({@link ModLabel}), clipped. */
    private static String modLabel(Texts t, String modId) {
        return clip(ModLabel.of(t, modId));
    }

    private static boolean knownMod(String modId) {
        return modId != null && !modId.isBlank() && !ModGuess.UNKNOWN.equalsIgnoreCase(modId.trim());
    }

    private static Optional<String> clean(Optional<String> s) {
        return s == null ? Optional.empty() : s.map(String::trim).filter(v -> !v.isEmpty());
    }

    private static String clip(String s) {
        return s.length() > MAX_PART ? s.substring(0, MAX_PART - 3) + "..." : s;
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
