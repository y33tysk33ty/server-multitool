package servermultitool.core.alert;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Every alert the mod can send to Discord, with its config id, its module and the placeholders its text may use. */
public enum AlertEvent {
    TEST("test", "core"),
    CRASH("crash", "crash_detective", "mod", "cause", "where", "repeats"),
    WATCHDOG("watchdog", "crash_detective", "seconds", "mod", "stuck", "where", "repeats"),
    FROZEN("frozen", "crash_detective", "seconds", "stuck", "player", "repeats"),
    STILL_FROZEN("stillFrozen", "crash_detective", "seconds", "stuck", "player", "repeats"),
    RECOVERED("recovered", "crash_detective", "seconds", "stuck"),
    STARTUP_CRASH("startupCrash", "crash_detective", "mod", "cause", "report"),
    STARTUP_CRASH_DETAILS("startupCrashDetails", "crash_detective", "mod", "cause", "report"),
    STARTUP_FREEZE_KILLED("startupFreezeKilled", "crash_detective", "stuck", "report"),
    STARTUP_WATCHDOG("startupWatchdog", "crash_detective", "stuck", "report"),
    STARTUP_HARD_KILL_SIGNS("startupHardKillSigns", "crash_detective", "signs", "report"),
    STARTUP_HARD_KILL_QUIET("startupHardKillQuiet", "crash_detective", "report"),
    STARTUP_CLEAN("startupClean", "crash_detective", "report"),
    LAG_TREND("lagTrend", "lag_detective", "mod", "percent", "where", "mspt", "report"),
    LAG_SUSTAINED("lagSustained", "lag_detective", "mod", "percent", "where", "mspt", "report"),
    LAG_MANUAL("lagManual", "lag_detective", "mod", "percent", "where", "mspt", "report"),
    LAG_HEALTHY("lagHealthy", "lag_detective", "mod", "percent", "report"),
    /** A Block Log rollback or undo finished. */
    ROLLBACK("rollback", "block_log", "staff", "player", "count");

    /** Placeholders every event has. */
    public static final List<String> ALWAYS = List.of("details", "fixes", "title", "server");

    private static final Map<String, String> SAMPLES = Map.ofEntries(
            Map.entry("mod", "Example Mod"),
            Map.entry("cause", "Example Mod (ticking an entity)"),
            Map.entry("where", "minecraft:overworld at 100 64 -200"),
            Map.entry("repeats", "3 crashes like this in 7 days."),
            Map.entry("seconds", "42"),
            Map.entry("stuck", "ExampleMod tick handler"),
            Map.entry("player", "Steve"),
            Map.entry("signs", "memory was nearly full"),
            Map.entry("percent", "35"),
            Map.entry("mspt", "58.3"),
            Map.entry("report", "crash-2026-01-01_00-00-00.txt"),
            Map.entry("staff", "Admin"),
            Map.entry("count", "1240"));

    private final String id;
    private final String moduleId;
    private final List<String> placeholders;

    AlertEvent(String id, String moduleId, String... placeholders) {
        this.id = id;
        this.moduleId = moduleId;
        this.placeholders = List.of(placeholders);
    }

    public String id() {
        return id;
    }

    public String moduleId() {
        return moduleId;
    }

    /** The event's own placeholders, without braces (the {@link #ALWAYS common} ones are not included). */
    public List<String> placeholders() {
        return placeholders;
    }

    /** Made-up values for every own placeholder, used by {@code /smt alert test <event>}. */
    public Map<String, String> sampleValues() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String p : placeholders) {
            out.put(p, SAMPLES.get(p));
        }
        return out;
    }

    public static Optional<AlertEvent> byId(String id) {
        for (AlertEvent e : values()) {
            if (e.id.equals(id)) {
                return Optional.of(e);
            }
        }
        return Optional.empty();
    }

    public static List<AlertEvent> forModule(String moduleId) {
        List<AlertEvent> out = new ArrayList<>();
        for (AlertEvent e : values()) {
            if (e.moduleId.equals(moduleId)) {
                out.add(e);
            }
        }
        return out;
    }
}
