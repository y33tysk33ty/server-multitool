package servermultitool.core.lag;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.AlertEvent;
import servermultitool.core.alert.Location;
import servermultitool.core.alert.Severity;
import servermultitool.core.alert.SuggestedFix;
import servermultitool.core.text.ModLabel;
import servermultitool.core.text.Texts;

/** Turns findings into the staff-facing report text and the alert. All wording comes from {@link Texts}. */
public final class LagReport {
    static final String MODULE_ID = "lag_detective";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);

    private LagReport() {}

    /**
     * The report text. {@link Severity#INFO} means a staff check on a server that is not slow: the report then says
     * the server looks healthy and lists the biggest costs, not causes.
     */
    public static String reportText(Texts t, LagTrigger.Reason reason, Severity severity,
                                    Optional<TrendDetector.Trend> trend, double tpsNow, double msptNow, Findings f,
                                    List<Growth> growth, boolean sparkPresent, long timeMillis) {
        return reportText(t, reason, severity, trend, tpsNow, msptNow, f, growth, sparkPresent, timeMillis, false);
    }

    /** @param tickFromGame true when the whole-tick timer is missing and tick time is the game's own counter */
    public static String reportText(Texts t, LagTrigger.Reason reason, Severity severity,
                                    Optional<TrendDetector.Trend> trend, double tpsNow, double msptNow, Findings f,
                                    List<Growth> growth, boolean sparkPresent, long timeMillis, boolean tickFromGame) {
        return reportText(t, reason, severity, trend, tpsNow, msptNow, f, growth, sparkPresent, timeMillis, tickFromGame,
                0);
    }

    /**
     * @param freshNoteSeconds above 0: the suspect the alert leads with is dropped items that are mostly younger than
     *                         this many seconds, and its lines get a note that a player may be picking them up
     */
    public static String reportText(Texts t, LagTrigger.Reason reason, Severity severity,
                                    Optional<TrendDetector.Trend> trend, double tpsNow, double msptNow, Findings f,
                                    List<Growth> growth, boolean sparkPresent, long timeMillis, boolean tickFromGame,
                                    int freshNoteSeconds) {
        return reportText(t, reason, severity, trend, tpsNow, msptNow, f, growth, sparkPresent, timeMillis, tickFromGame,
                freshNoteSeconds, TickPace.NORMAL_RATE);
    }

    /** @param rate the TPS the server is told to run at; named in the report when it is not 20 */
    public static String reportText(Texts t, LagTrigger.Reason reason, Severity severity,
                                    Optional<TrendDetector.Trend> trend, double tpsNow, double msptNow, Findings f,
                                    List<Growth> growth, boolean sparkPresent, long timeMillis, boolean tickFromGame,
                                    int freshNoteSeconds, double rate) {
        Optional<Suspect> noteFor = freshNoteSeconds > 0 ? alertTop(f) : Optional.empty();
        boolean healthy = severity == Severity.INFO;
        List<String> lines = new ArrayList<>();
        lines.add(t.get("lag.report.title"));
        lines.add(t.get("lag.report.reason." + reason.name().toLowerCase(Locale.ROOT)));
        if (healthy) {
            lines.add(t.get("lag.report.healthy"));
        }
        lines.add(t.get("lag.report.now", num(tpsNow), num(msptNow)));
        if (rate != TickPace.NORMAL_RATE) {
            lines.add(t.get("lag.report.tickRate", rate == Math.rint(rate) ? count((long) rate) : num(rate)));
        }
        lines.add(t.get("lag.report.time", TIME.format(Instant.ofEpochMilli(timeMillis))));
        trend.ifPresent(tr -> lines.add(t.get(tr.measure() == TrendDetector.Measure.MSPT ? "lag.report.trendMspt"
                : "lag.report.trend", num(tr.from()), num(tr.to()), tr.minutes())));

        lines.add("");
        if (f.suspects().isEmpty()) {
            lines.add(t.get("lag.report.noSuspects"));
        } else {
            lines.add(t.get(healthy ? "lag.report.biggestHeader" : "lag.report.suspectsHeader"));
            int rank = 1;
            for (Suspect s : f.suspects()) {
                if (healthy) {
                    lines.add(t.get("lag.report.cost", rank++, what(t, s.subject()), where(t, s.subject()),
                            num(s.sharePercent())));
                } else {
                    lines.add(t.get("lag.report.suspect", rank++, what(t, s.subject()), where(t, s.subject()),
                            num(s.sharePercent()), confidence(t, s.confidence())));
                }
                if (!s.relatedGrowth().isEmpty()) {
                    lines.add("   " + t.get("lag.report.grew", s.relatedGrowth().stream().map(g -> growthShort(t, g))
                            .collect(Collectors.joining("; "))));
                }
                if (!s.playersNearby().isEmpty()) {
                    lines.add("   " + t.get("lag.report.playersNearby", String.join(", ", s.playersNearby())));
                }
                s.lastInteractor().ifPresent(p -> lines.add("   " + t.get("lag.report.lastInteractor", p)));
                if (noteFor.isPresent() && noteFor.get() == s) {
                    lines.add("   " + t.get("lag.report.freshItems", freshNoteSeconds));
                }
            }
        }
        if (f.notShown() > 0) {
            lines.add(t.get("lag.report.notShown", count(f.notShown())));
        }
        if (f.timedInGroups()) {
            lines.add(t.get("lag.report.timedInGroups", count(TickTimings.DEFAULT_MAX_SUBJECTS)));
        }
        if (f.spreadOut() && !healthy) {
            lines.add(t.get("lag.report.spreadOut"));
        }
        for (MemoryFinding m : f.memory()) {
            String line = memoryLine(t, m, f, healthy);
            if (line != null) {
                lines.add(line);
            }
        }
        if (!f.notMeasured().isEmpty()) {
            lines.add(t.get("lag.report.notMeasured", kindList(t, f.notMeasured())));
        }
        if (!f.unconfirmed().isEmpty()) {
            lines.add(t.get("lag.report.unconfirmed", kindList(t, f.unconfirmed())));
        }
        if (!f.nothingTicking().isEmpty()) {
            lines.add(t.get("lag.report.nothingTicking", kindList(t, f.nothingTicking())));
        }
        if (tickFromGame) {
            lines.add(t.get("lag.report.tickFromGame"));
        }
        if (!growth.isEmpty()) {
            lines.add("");
            lines.add(t.get("lag.report.growthHeader"));
            for (Growth g : growth) {
                lines.add("- " + growthShort(t, g));
            }
        }
        if (sparkPresent) {
            lines.add("");
            lines.add(t.get("lag.report.sparkHint"));
        }
        return String.join("\n", lines) + "\n";
    }

    /** The reason is passed in (not in the brief's signature) because trend presence alone can't tell sustained from manual. */
    public static Alert alert(Texts t, LagTrigger.Reason reason, Severity sev, Findings f, Optional<TrendDetector.Trend> trend,
                              Optional<String> reportFile, Function<Suspect, List<SuggestedFix>> fixes) {
        return alert(t, reason, sev, f, trend, reportFile, fixes, 0);
    }

    /** @param freshNoteSeconds above 0: adds the "dropped in the last N seconds" note (see {@link #reportText}) */
    public static Alert alert(Texts t, LagTrigger.Reason reason, Severity sev, Findings f, Optional<TrendDetector.Trend> trend,
                              Optional<String> reportFile, Function<Suspect, List<SuggestedFix>> fixes,
                              int freshNoteSeconds) {
        return alert(t, reason, sev, f, trend, reportFile, fixes, freshNoteSeconds, Double.NaN);
    }

    /** @param msptNow average tick time for the {mspt} value; NaN (unknown) leaves the value out */
    public static Alert alert(Texts t, LagTrigger.Reason reason, Severity sev, Findings f, Optional<TrendDetector.Trend> trend,
                              Optional<String> reportFile, Function<Suspect, List<SuggestedFix>> fixes,
                              int freshNoteSeconds, double msptNow) {
        boolean healthy = sev == Severity.INFO;
        String title = healthy ? t.get("lag.alert.title.healthy")
                : t.get("lag.alert.title." + reason.name().toLowerCase(Locale.ROOT));
        // a mod's total has no place and no fixes: lead with the biggest thing staff can go to, if there is one
        Optional<Suspect> top = alertTop(f);
        String body;
        if (healthy) {
            body = top.map(s -> t.get("lag.alert.body.healthy", what(t, s.subject()), where(t, s.subject()),
                    num(s.sharePercent()))).orElse(t.get("lag.alert.body.healthyNone"));
        } else if (top.isPresent()) {
            Suspect s = top.get();
            body = t.get("lag.alert.body.suspect", what(t, s.subject()), where(t, s.subject()), num(s.sharePercent()),
                    confidence(t, s.confidence()));
        } else if (f.spreadOut()) {
            body = t.get("lag.alert.body.spread");
        } else {
            body = t.get("lag.alert.body.none");
        }
        StringBuilder sb = new StringBuilder(body);
        if (freshNoteSeconds > 0 && top.isPresent()) {
            sb.append(' ').append(t.get("lag.report.freshItems", freshNoteSeconds));
        }
        if (top.isEmpty() || f.memory().contains(MemoryFinding.JAVA_MEMORY_PRESSURE)) {
            for (MemoryFinding m : f.memory()) {
                String line = memoryLine(t, m, f, healthy);
                if (line != null) {
                    sb.append(' ').append(line);
                }
            }
        }
        Optional<Location> loc = top.map(Suspect::subject).filter(Subject::hasPosition)
                .map(s -> new Location(s.dimension(), s.x(), s.y(), s.z()));
        // a healthy server needs no fixing: no buttons, and no fix tokens issued
        List<SuggestedFix> fixList = healthy ? List.of() : top.map(fixes).orElse(List.of());
        String key = "lag:" + reason.name() + ":" + top.map(s -> s.subject().id()).orElse("none");
        AlertEvent event = healthy ? AlertEvent.LAG_HEALTHY : switch (reason) {
            case TREND -> AlertEvent.LAG_TREND;
            case SUSTAINED -> AlertEvent.LAG_SUSTAINED;
            case MANUAL -> AlertEvent.LAG_MANUAL;
        };
        Map<String, String> values = new LinkedHashMap<>();
        top.ifPresent(s -> {
            if (!s.subject().modId().isEmpty()) {
                values.put("mod", ModLabel.of(t, s.subject().modId()));
            }
            values.put("percent", num(s.sharePercent()));
            if (!healthy) {
                values.put("where", where(t, s.subject()));
            }
        });
        if (!healthy && !Double.isNaN(msptNow)) {
            values.put("mspt", num(msptNow));
        }
        reportFile.ifPresent(r -> values.put("report", r));
        return new Alert(MODULE_ID, sev, title, sb.toString(), loc, fixList, reportFile, key, Optional.of(event), values);
    }

    /** The suspect an alert leads with: the biggest one staff can go to (not a mod's total), else the biggest. */
    public static Optional<Suspect> alertTop(Findings f) {
        return f.suspects().stream().filter(s -> s.subject().kind() != Subject.Kind.MOD).findFirst()
                .or(() -> f.suspects().stream().findFirst());
    }

    /** One line naming a suspect, where it is and its share of tick time; Crash Detective's "biggest lag cost". */
    public static String hotspotLine(Texts t, Suspect s) {
        return t.get("crash.hotspot", what(t, s.subject()), where(t, s.subject()), num(s.sharePercent()));
    }

    /**
     * "Outside memory not measured" only matters when no single suspect explains a slowdown (nothing found, or the
     * lag is spread out); otherwise, and on a healthy server, it is left out.
     */
    private static String memoryLine(Texts t, MemoryFinding m, Findings f, boolean healthy) {
        return switch (m) {
            case JAVA_MEMORY_PRESSURE -> t.get("lag.report.memory.pressure");
            case OUTSIDE_JAVA_GROWTH -> {
                String line = t.get("lag.report.memory.outside");
                Optional<String> mod = f.suspects().stream().limit(3)
                        .filter(s -> s.subject().kind() == Subject.Kind.MOD_HANDLER)
                        .filter(s -> !SuspectRanker.UNSPLIT_ID.equals(s.subject().id()) && !s.subject().modId().isEmpty())
                        .map(s -> s.subject().modId()).findFirst();
                yield mod.map(id -> line + t.get("lag.report.memory.outsideSuspect", id)).orElse(line);
            }
            case OUTSIDE_JAVA_NOT_MEASURED -> !healthy && (f.suspects().isEmpty() || f.spreadOut())
                    ? t.get("lag.report.memory.outsideNotMeasured") : null;
            case NONE -> null;
        };
    }

    private static String what(Texts t, Subject s) {
        if (s.kind() == Subject.Kind.MOD_HANDLER && SuspectRanker.UNSPLIT_ID.equals(s.id())) {
            return t.get("lag.kind.unsplit");
        }
        if (s.kind() == Subject.Kind.CHUNK && s.hasPosition()) {
            return t.get("lag.report.whatChunk", s.x() >> 4, s.z() >> 4, dimName(t, s.dimension()));
        }
        if (s.kind() == Subject.Kind.MOD) {
            return t.get("lag.report.whatMod");
        }
        return t.get("lag.report.what", kindName(t, s.kind()), s.id());
    }

    private static String where(Texts t, Subject s) {
        List<String> parts = new ArrayList<>();
        if (!s.modId().isEmpty()) {
            parts.add(t.get("lag.report.fromMod", s.modId()));
        }
        if (s.hasPosition()) {
            parts.add(t.get("lag.report.at", new Location(s.dimension(), s.x(), s.y(), s.z()).describe()));
        }
        return parts.isEmpty() ? t.get("lag.report.noWhere") : String.join(", ", parts);
    }

    private static String growthShort(Texts t, Growth g) {
        return t.get("lag.report.growthShort", growthWhat(t, g), count(g.from()), count(g.to()), g.minutes());
    }

    /** What grew, in plain words. */
    private static String growthWhat(Texts t, Growth g) {
        Optional<Category> c = g.category();
        if (c.isPresent()) {
            ChunkRef w = g.where().orElseThrow();
            return t.get("lag.growth.inChunk", t.get("lag.growth.category." + c.get().name().toLowerCase(Locale.ROOT)),
                    dimName(t, w.dimension()), w.chunkX(), w.chunkZ());
        }
        if (g.what().startsWith(Growth.BLOCK_ENTITIES_PREFIX)) {
            return t.get("lag.growth.modBlockEntities", g.what().substring(Growth.BLOCK_ENTITIES_PREFIX.length()));
        }
        if (g.what().startsWith(Growth.LOADED_CHUNKS_PREFIX)) {
            return t.get("lag.growth.loadedChunks",
                    dimName(t, g.what().substring(Growth.LOADED_CHUNKS_PREFIX.length())));
        }
        return t.get("lag.growth.entityType", g.what());
    }

    /** "the Overworld" etc. for the three vanilla dimensions, the id for any other. */
    private static String dimName(Texts t, String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> t.get("lag.dim.overworld");
            case "minecraft:the_nether" -> t.get("lag.dim.nether");
            case "minecraft:the_end" -> t.get("lag.dim.end");
            default -> dimension;
        };
    }

    private static String count(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    private static String kindList(Texts t, java.util.Set<Subject.Kind> kinds) {
        return kinds.stream().sorted().map(k -> kindName(t, k)).collect(Collectors.joining(", "));
    }

    private static String kindName(Texts t, Subject.Kind k) {
        return t.get(switch (k) {
            case BLOCK_ENTITY -> "lag.kind.blockEntity";
            case ENTITY -> "lag.kind.entity";
            case ENTITY_TYPE -> "lag.kind.entityType";
            case MOD_HANDLER -> "lag.kind.modHandler";
            case CHUNK -> "lag.kind.chunk";
            case BLOCK_ENTITY_TYPE -> "lag.kind.blockEntityType";
            case MOD -> "lag.kind.mod";
        });
    }

    private static String confidence(Texts t, Confidence c) {
        return t.get("lag.confidence." + c.name().toLowerCase(Locale.ROOT));
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
