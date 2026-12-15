package servermultitool.core.lag;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import servermultitool.core.config.SectionReader;

/** Lag Detective settings, read from the root of {@code lag-detective.json}. */
public record LagSettings(
        int sustainedMsptThreshold,
        int sustainedSeconds,
        int trendWindowMinutes,
        double trendDropTps,
        double trendRiseMspt,
        double trendMinMspt,
        int investigationSeconds,
        int cooldownMinutes,
        int snapshotIntervalMinutes,
        double criticalTps,
        int criticalSharePercent,
        int fixTokenMinutes,
        int cullLeave,
        List<String> protectedEntityTypes,
        int freshItemGraceSeconds) {

    private static final Pattern ENTRY = Pattern.compile("#?[a-z0-9_.-]+:[a-z0-9_./-]+");

    public LagSettings {
        protectedEntityTypes = List.copyOf(protectedEntityTypes);
    }

    public static LagSettings defaults() {
        return new LagSettings(50, 10, 30, 3.0, 15.0, 20.0, 30, 10, 5, 15.0, 40, 10, 5, List.of(), 60);
    }

    public static LagSettings read(SectionReader r) {
        LagSettings d = defaults();
        int sustainedMspt = r.intKey("sustainedMsptThreshold", d.sustainedMsptThreshold, 20, 1000, "20-1000",
                "Average tick time in milliseconds that counts as lagging. 50 ms is the most a tick can take at\n"
                        + "full speed (20 TPS).");
        int sustainedSeconds = r.intKey("sustainedSeconds", d.sustainedSeconds, 3, 300, "3-300",
                "Seconds the server must lag before an investigation starts.");
        int trendWindow = r.intKey("trendWindowMinutes", d.trendWindowMinutes, 10, 240, "10-240",
                "Minutes watched for a slow slide in speed.");
        double trendDrop = r.doubleKey("trendDropTps", d.trendDropTps, 0.5, 15.0, "0.5-15.0",
                "TPS drop over the window that starts an investigation.");
        double trendRise = r.doubleKey("trendRiseMspt", d.trendRiseMspt, 1.0, 1000.0, "1.0-1000.0",
                "How much slower (in milliseconds) each tick must get over the window to warn early.");
        double trendMin = r.doubleKey("trendMinMspt", d.trendMinMspt, 1.0, 1000.0, "1.0-1000.0",
                "Ticks must take at least this long (in milliseconds) before getting slower counts.");
        int investigation = r.intKey("investigationSeconds", d.investigationSeconds, 10, 300, "10-300",
                "Seconds an investigation measures.");
        int cooldown = r.intKey("cooldownMinutes", d.cooldownMinutes, 1, 1440, "1-1440",
                "Minutes before the next automatic investigation.");
        int snapshot = r.intKey("snapshotIntervalMinutes", d.snapshotIntervalMinutes, 1, 60, "1-60",
                "Minutes between world snapshots (counts of mobs, items and machines per chunk).");
        double critical = r.doubleKey("criticalTps", d.criticalTps, 1.0, 19.5, "1.0-19.5",
                "TPS below which a lag source counts as critical.");
        int criticalShare = r.intKey("criticalSharePercent", d.criticalSharePercent, 5, 100, "5-100",
                "Percent of tick time one source must use to count as critical.");
        int fixToken = r.intKey("fixTokenMinutes", d.fixTokenMinutes, 1, 120, "1-120",
                "Minutes a fix button stays valid.");
        int cullLeave = r.intKey("cullLeave", d.cullLeave, 0, 1000, "0-1000",
                "Mobs left alive per group when culling.");
        int freshGrace = r.intKey("freshItemGraceSeconds", d.freshItemGraceSeconds, 0, 600, "0-600",
                "Dropped items younger than this many seconds may be picked up soon, so an automatic alert about\n"
                        + "them waits and checks again once. 0 turns the wait off.");
        List<String> rawProtected = r.stringListKey("protectedEntityTypes", List.of(),
                "Entity ids or tags that fixes never touch.\n"
                        + "Example: [\"minecraft:villager\", \"#minecraft:raiders\"]\n"
                        + "Allowed: a list of entity ids (mod:name) or tags (#mod:name).");
        List<String> valid = new ArrayList<>();
        for (String entry : rawProtected) {
            if (ENTRY.matcher(entry).matches()) {
                valid.add(entry);
            } else {
                r.warnKey("protectedEntityTypes", "\"" + entry + "\" is not an entity id or #tag, ignored");
            }
        }
        return new LagSettings(sustainedMspt, sustainedSeconds, trendWindow, trendDrop, trendRise, trendMin,
                investigation, cooldown,
                snapshot, critical, criticalShare, fixToken, cullLeave, valid, freshGrace);
    }
}
