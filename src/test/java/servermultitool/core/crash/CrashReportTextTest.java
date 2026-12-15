package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import servermultitool.core.activity.ActivityEntry;
import servermultitool.core.activity.ActivityType;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.Severity;
import servermultitool.core.text.Texts;

class CrashReportTextTest {
    private static final Texts T = Texts.loadDefault();
    private static final ModGuess GUESS = new ModGuess("sophisticatedstorage", CrashConfidence.LIKELY,
            List.of("sophisticatedcore", "forge"), List.of());
    private static final ModGuess UNKNOWN = new ModGuess("unknown", CrashConfidence.POSSIBLE, List.of(), List.of());

    private static CrashNote note(boolean alertSent) {
        return new CrashNote(1_000_000L, "CRASH", GUESS, Optional.of("overworld 10 64 -20"),
                Optional.of("2 players, 14 mobs, 3 machines"), alertSent);
    }

    private static RollingSnapshot snap() {
        return new RollingSnapshot(990_000L, 12.5, 80.0, 900L << 20, 1000L << 20, List.of("Alex", "Sam"),
                Optional.of("Grinder (examplemachines)"), 7200);
    }

    @Test
    void quickAlertNamesModWhereAndRepeat() {
        Alert a = CrashReportText.quickCrashAlert(T, GUESS, Optional.of("overworld 10 64 -20"), 3, 7, false, 0);
        assertEquals(Severity.CRITICAL, a.severity());
        assertEquals("crash_detective", a.moduleId());
        assertEquals("crash:crash:sophisticatedstorage", a.dedupeKey());
        assertEquals("Server crashed", a.title());
        assertTrue(a.body().contains("sophisticatedstorage"));
        assertTrue(a.body().contains("likely"));
        assertTrue(a.body().contains("overworld 10 64 -20"));
        assertTrue(a.body().contains("3rd crash like this in 7 days"), a.body());
        assertTrue(a.body().contains("full report"), a.body().toLowerCase());
    }

    @Test
    void repeatLineOnlyFromTwo() {
        assertFalse(CrashReportText.quickCrashAlert(T, GUESS, Optional.empty(), 0, 7, false, 0).body().contains("like this"));
        assertFalse(CrashReportText.quickCrashAlert(T, GUESS, Optional.empty(), 1, 7, false, 0).body().contains("like this"));
        assertTrue(CrashReportText.quickCrashAlert(T, GUESS, Optional.empty(), 2, 1, false, 0).body()
                .contains("2nd crash like this in 1 day."));
    }

    @Test
    void ordinals() {
        int[] ns = {2, 3, 4, 11, 12, 13, 21, 22, 23, 101, 111};
        String[] want = {"2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "23rd", "101st", "111th"};
        for (int i = 0; i < ns.length; i++) {
            assertEquals(want[i], CrashReportText.ordinal(ns[i]));
        }
    }

    @Test
    void watchdogRepeatUsesFreezeWording() {
        String w = CrashReportText.quickCrashAlert(T, GUESS, Optional.empty(), 2, 7, true, 60).body();
        assertTrue(w.contains("2nd freeze like this in 7 days"), w);
        assertFalse(w.contains("crash like this"), w);
        String c = CrashReportText.quickCrashAlert(T, GUESS, Optional.empty(), 2, 7, false, 0).body();
        assertTrue(c.contains("2nd crash like this in 7 days"), c);
    }

    @Test
    void freezeReportSaysWhatItWasStuckDoing() {
        ModGuess g = new ModGuess("examplemachines", CrashConfidence.LIKELY, List.of(),
                List.of(new StackTraceElement("com.example.machines.GrinderBlockEntity", "tick", "G.java", 10)));
        CrashNote n = new CrashNote(1_000_000L, "FREEZE", g, Optional.empty(), Optional.empty(), false);
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.FREEZE_KILLED, Optional.of(n), Optional.empty(),
                List.of(), 0, 7, List.of(), Optional.empty());
        assertTrue(r.contains("Stuck in examplemachines running GrinderBlockEntity.tick."), r);
        CrashNote none = new CrashNote(1_000_000L, "FREEZE", GUESS, Optional.empty(), Optional.empty(), false);
        String r2 = CrashReportText.fullReport(T, StartupVerdict.Kind.FREEZE_KILLED, Optional.of(none),
                Optional.empty(), List.of(), 0, 7, List.of(), Optional.empty());
        assertFalse(r2.contains("Stuck in"), r2);
    }

    private static final ModGuess VANILLA = new ModGuess("minecraft", CrashConfidence.POSSIBLE, List.of(),
            List.of(new StackTraceElement("net.minecraft.world.entity.item.ItemEntity", "m_32070_", "I.java", 5)));

    @Test
    void vanillaFreezeAlertsAndReportSayWhatMinecraftWasDoing() {
        FreezeFindings ff = new FreezeFindings(VANILLA, "ItemEntity code", Optional.empty(), Optional.empty(), 20_000);
        for (FreezeEvent.Kind k : FreezeEvent.Kind.values()) {
            String body = CrashReportText.freezeAlert(T, new FreezeEvent(k, 20_000), ff, 0, 7).body();
            assertTrue(body.contains(k == FreezeEvent.Kind.RECOVERED
                    ? "It had been stuck in Minecraft itself running ItemEntity code"
                    : "Stuck in Minecraft itself running ItemEntity code"), body);
            assertFalse(body.contains("Stuck."), body);
            assertFalse(body.contains("Most likely cause"), body);
        }
        String w = CrashReportText.quickCrashAlert(T, VANILLA, Optional.empty(), 0, 7, true, 60).body();
        assertTrue(w.contains("Stuck in Minecraft itself running ItemEntity code"), w);
        assertFalse(w.contains("could not be pinned"), w);
        assertTrue(w.contains("No mod was found in the stuck code; Minecraft itself was busy"), w);
        assertFalse(w.contains("Most likely cause"), w);
        CrashNote n = new CrashNote(1_000_000L, "FREEZE", VANILLA, Optional.empty(), Optional.empty(), false);
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.FREEZE_KILLED, Optional.of(n), Optional.empty(),
                List.of(), 0, 7, List.of(), Optional.empty());
        assertTrue(r.contains("Stuck in Minecraft itself running ItemEntity code."), r);
        assertTrue(r.contains("No mod was found in the stuck code; Minecraft itself was busy"), r);
        assertFalse(r.contains("Most likely cause"), r);
        assertFalse(r.contains("Responsible mod: Minecraft"), r);
    }

    @Test
    void watchdogTitle() {
        Alert a = CrashReportText.quickCrashAlert(T, GUESS, Optional.empty(), 0, 7, true, 60);
        assertEquals("Server stopped by the watchdog after 60 s", a.title());
        assertEquals(Severity.CRITICAL, a.severity());
        assertEquals("crash:watchdog:sophisticatedstorage", a.dedupeKey());
    }

    @Test
    void emptyPartsLeaveNoDanglingPunctuation() {
        Alert a = CrashReportText.quickCrashAlert(T, UNKNOWN, Optional.of(""), 0, 7, false, 0);
        assertEquals("crash:crash:unknown", a.dedupeKey());
        assertFalse(a.body().contains("unknown"), a.body());
        assertFalse(a.body().contains("at ."), a.body());
        assertFalse(a.body().contains("  "), a.body());
        FreezeFindings f = new FreezeFindings(UNKNOWN, "", Optional.of(" "), Optional.empty(), 15000);
        String b = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.FROZEN, 15000), f, 0, 7).body();
        assertEquals("Stuck. A restart is probably needed.", b);
    }

    @Test
    void freezeAlertWording() {
        FreezeFindings f = new FreezeFindings(GUESS, "ChestBlockEntity.dropContents", Optional.of("overworld 1 2 3"),
                Optional.of("Steve"), 15000);
        Alert a = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.FROZEN, 15000), f, 2, 7);
        assertEquals(Severity.CRITICAL, a.severity());
        assertEquals("Server frozen for 15 s", a.title());
        assertTrue(a.body().startsWith("Stuck in sophisticatedstorage running ChestBlockEntity.dropContents at overworld 1 2 3, "
                + "Steve nearby (not blamed)."), a.body());
        assertTrue(a.body().contains("A restart is probably needed."));
        assertTrue(a.body().contains("2nd freeze like this in 7 days"));
        Alert still = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.STILL_FROZEN, 60000), f, 0, 7);
        assertEquals(Severity.CRITICAL, still.severity());
        assertEquals("Server still frozen after 60 s", still.title());
        assertFalse(a.dedupeKey().equals(still.dedupeKey()));
    }

    @Test
    void recoveredIsWarning() {
        FreezeFindings f = new FreezeFindings(GUESS, "X.y", Optional.empty(), Optional.empty(), 20000);
        Alert a = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.RECOVERED, 20000), f, 0, 7);
        assertEquals(Severity.WARNING, a.severity());
        assertEquals("Server recovered after 20 s", a.title());
        assertFalse(a.body().contains("restart"));
    }

    @Test
    void playersNeverBlamed() {
        FreezeFindings f = new FreezeFindings(GUESS, "X.y", Optional.empty(), Optional.of("Alex"), 15000);
        String body = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.FROZEN, 15000), f, 0, 7).body();
        assertTrue(body.contains("Alex nearby (not blamed)"));
        assertFalse(body.toLowerCase().contains("caused by"));
        ActivityEntry e = new ActivityEntry(UUID.randomUUID(), "Alex", ActivityType.BLOCK_BREAK, "minecraft:chest",
                "overworld", 10, 64, -20, 995_000L);
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.CRASH, Optional.of(note(true)), Optional.of(snap()),
                List.of(e), 1, 7, List.of(), Optional.empty());
        assertTrue(r.contains("not blamed"));
        assertTrue(r.contains("Alex"));
        assertFalse(r.toLowerCase().contains("caused by alex"));
    }

    @Test
    void fullReportSummaryFirst() {
        ActivityEntry e = new ActivityEntry(UUID.randomUUID(), "Alex", ActivityType.BLOCK_BREAK, "minecraft:chest",
                "overworld", 10, 64, -20, 995_000L);
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.CRASH, Optional.of(note(true)), Optional.of(snap()),
                List.of(e), 3, 7, List.of("[Server] boom", "[Server] bang"), Optional.of("crash-2026-12-07.txt"));
        String[] lines = r.split("\n");
        assertEquals("Crash report", lines[0]);
        int summary = r.indexOf("The server crashed.");
        assertTrue(summary > 0 && summary < r.indexOf("Responsible mod"), r);
        assertTrue(r.indexOf("Responsible mod: sophisticatedstorage (likely)") < r.indexOf("Players who last used"));
        assertTrue(r.indexOf("Players who last used") < r.indexOf("Around the spot: 2 players"));
        assertTrue(r.indexOf("Around the spot") < r.indexOf("Context:"));
        assertTrue(r.indexOf("Context:") < r.indexOf("3rd crash like this in 7 days"));
        assertTrue(r.contains("Other possibilities: sophisticatedcore, forge"));
        assertTrue(r.contains("crash-2026-12-07.txt"));
        assertTrue(r.contains("[Server] bang"));
        assertTrue(r.contains("5s before"), r);
    }

    @Test
    void fullReportHardKillWithoutNote() {
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.HARD_KILL_SIGNS, Optional.empty(), Optional.of(snap()),
                List.of(), 0, 7, List.of(), Optional.empty());
        assertTrue(r.contains("stopped without a crash report"));
        assertFalse(r.contains("like this"));
        assertFalse(r.contains("{0}"));
    }

    @Test
    void startupAlertKinds() {
        Alert crash = CrashReportText.startupAlert(T, StartupVerdict.Kind.CRASH, Optional.of(note(false)),
                Optional.of(snap()), 1, "r.txt");
        assertEquals(Severity.CRITICAL, crash.severity());
        assertTrue(crash.body().contains("r.txt"));
        assertEquals(Optional.of("r.txt"), crash.reportFile());
        Alert sent = CrashReportText.startupAlert(T, StartupVerdict.Kind.CRASH, Optional.of(note(true)),
                Optional.of(snap()), 1, "r.txt");
        assertEquals(Severity.WARNING, sent.severity());
        assertTrue(sent.body().contains("r.txt"));
        Alert fk = CrashReportText.startupAlert(T, StartupVerdict.Kind.FREEZE_KILLED, Optional.of(note(false)),
                Optional.empty(), 0, "r.txt");
        assertEquals(Severity.CRITICAL, fk.severity());
        Alert signs = CrashReportText.startupAlert(T, StartupVerdict.Kind.HARD_KILL_SIGNS, Optional.empty(),
                Optional.of(snap()), 0, "r.txt");
        assertEquals(Severity.WARNING, signs.severity());
        assertTrue(signs.body().contains("signs of trouble."), signs.body());
        assertFalse(signs.body().contains("memory was"), signs.body());
        assertEquals(Severity.INFO, CrashReportText.startupAlert(T, StartupVerdict.Kind.CLEAN, Optional.empty(),
                Optional.empty(), 0, "r.txt").severity());
    }

    @Test
    void quietHardKillIsInfoLogOnly() {
        Alert a = CrashReportText.startupAlert(T, StartupVerdict.Kind.HARD_KILL_QUIET, Optional.empty(),
                Optional.of(snap()), 0, "r.txt");
        assertEquals(Severity.INFO, a.severity());
        assertEquals("crash_detective", a.moduleId());
        assertTrue(a.body().contains("r.txt"));
    }

    @Test
    void alertBodiesStayUnderDiscordLimit() {
        String huge = "x".repeat(5000);
        Alert q = CrashReportText.quickCrashAlert(T, GUESS, Optional.of(huge), 5, 7, false, 0);
        assertTrue(q.body().length() < 1800);
        FreezeFindings f = new FreezeFindings(GUESS, huge, Optional.of(huge), Optional.of(huge), 15000);
        assertTrue(CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.FROZEN, 15000), f, 5, 7)
                .body().length() < 1800);
        CrashNote n = new CrashNote(1L, "CRASH", GUESS, Optional.of(huge), Optional.empty(), false);
        assertTrue(CrashReportText.startupAlert(T, StartupVerdict.Kind.CRASH, Optional.of(n), Optional.empty(), 5, "r.txt")
                .body().length() < 1800);
    }

    @Test
    void noWebhookInAnyText() {
        String url = "https://discord.com/api/webhooks/123/secret-token";
        // texts never take settings; build everything and make sure the URL cannot appear
        StringBuilder all = new StringBuilder();
        all.append(CrashReportText.quickCrashAlert(T, GUESS, Optional.of("a"), 3, 7, true, 60).body());
        all.append(CrashReportText.fullReport(T, StartupVerdict.Kind.CRASH, Optional.of(note(true)), Optional.of(snap()),
                List.of(), 3, 7, List.of("log"), Optional.empty()));
        assertFalse(all.toString().contains(url));
        assertFalse(all.toString().contains("webhooks"));
    }

    private static Alert signsAlert(Optional<RollingSnapshot> sn, java.util.List<CrashSigns.Reason> r) {
        return CrashReportText.startupAlert(T, StartupVerdict.Kind.HARD_KILL_SIGNS, Optional.empty(), sn, 0, 7, "r.txt", r);
    }

    @Test
    void onlyGivenReasonsAreListed() {
        Alert a = signsAlert(Optional.of(snap()), List.of(CrashSigns.Reason.MEMORY_FULL));
        assertTrue(a.body().contains("signs of trouble: memory was 90% full."), a.body());
        assertFalse(a.body().contains("ticks were taking"), a.body());
        Alert b = signsAlert(Optional.of(snap()), List.of(CrashSigns.Reason.HEAVY_LAG, CrashSigns.Reason.FREEZE_RECORDED));
        assertTrue(b.body().contains("ticks were taking 80 ms, a freeze was recorded"), b.body());
        assertFalse(b.body().contains("memory was"), b.body());
    }

    @Test
    void freezeOnlyHasNoNumbersAndNoSnapshotPhrase() {
        Alert a = signsAlert(Optional.empty(), List.of(CrashSigns.Reason.FREEZE_RECORDED));
        assertTrue(a.body().contains("signs of trouble: a freeze was recorded."), a.body());
        assertFalse(a.body().contains("health picture"), a.body());
        Alert withSnap = signsAlert(Optional.of(snap()), List.of(CrashSigns.Reason.FREEZE_RECORDED));
        assertFalse(withSnap.body().contains("ms"), withSnap.body());
        assertFalse(withSnap.body().contains("%"), withSnap.body());
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.HARD_KILL_SIGNS, Optional.empty(),
                Optional.of(snap()), List.of(), 0, 7, List.of(), Optional.empty(), List.of(CrashSigns.Reason.FREEZE_RECORDED));
        assertTrue(r.contains("Signs of trouble: a freeze was recorded."), r);
    }

    @Test
    void noReasonsListGivesNoList() {
        Alert a = signsAlert(Optional.of(snap()), List.of());
        assertTrue(a.body().contains("signs of trouble."), a.body());
        assertFalse(a.body().contains("health picture"), a.body());
        assertFalse(a.body().contains("memory was"), a.body());
    }

    @Test
    void unknownSpeedIsLeftOut() {
        RollingSnapshot noSpeed = new RollingSnapshot(990_000L, Double.NaN, Double.NaN, 1L << 20, 2L << 20,
                List.of(), Optional.empty(), 60);
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.HARD_KILL_QUIET, Optional.empty(),
                Optional.of(noSpeed), List.of(), 0, 7, List.of(), Optional.empty());
        assertFalse(r.contains("NaN"), r);
        assertFalse(r.contains("TPS"), r);
        assertTrue(r.contains("Memory"), r);
    }

    // ---- final review fixes ----

    private static final ModGuess FRAMED = new ModGuess("examplemachines", CrashConfidence.LIKELY, List.of(),
            List.of(new StackTraceElement("com.example.machines.GrinderBlockEntity", "tick", "G.java", 10)));

    private static CrashNote watchdogNote(ModGuess g, boolean alertSent) {
        return new CrashNote(1_000_000L, "WATCHDOG", g, Optional.empty(), Optional.empty(), alertSent,
                Optional.of(CrashFingerprint.FREEZE));
    }

    @Test
    void watchdogStartupAlertUsesFreezeWording() {
        Alert a = CrashReportText.startupAlert(T, StartupVerdict.Kind.CRASH, Optional.of(watchdogNote(FRAMED, false)),
                Optional.empty(), 3, 7, "r.txt");
        assertTrue(a.body().contains("3rd freeze like this in 7 days"), a.body());
        assertFalse(a.body().contains("crash like this"), a.body());
        assertFalse(a.title().contains("crashed"), a.title());
        assertFalse(a.body().contains("crashed"), a.body());
        assertTrue(a.title().contains("watchdog"), a.title());
        Alert c = CrashReportText.startupAlert(T, StartupVerdict.Kind.CRASH, Optional.of(note(false)),
                Optional.empty(), 3, 7, "r.txt");
        assertTrue(c.body().contains("3rd crash like this in 7 days"), c.body());
    }

    @Test
    void watchdogReportUsesFreezeWordingAndSaysWhereItWasStuck() {
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.CRASH, Optional.of(watchdogNote(VANILLA, true)),
                Optional.empty(), List.of(), 3, 7, List.of(), Optional.empty());
        assertTrue(r.contains("3rd freeze like this in 7 days"), r);
        assertFalse(r.contains("crash like this"), r);
        assertTrue(r.contains("Stuck in Minecraft itself running ItemEntity code."), r);
        String m = CrashReportText.fullReport(T, StartupVerdict.Kind.CRASH, Optional.of(watchdogNote(FRAMED, true)),
                Optional.empty(), List.of(), 0, 7, List.of(), Optional.empty());
        assertTrue(m.contains("Stuck in examplemachines running GrinderBlockEntity.tick."), m);
        String plain = CrashReportText.fullReport(T, StartupVerdict.Kind.CRASH, Optional.of(note(true)),
                Optional.empty(), List.of(), 3, 7, List.of(), Optional.empty());
        assertTrue(plain.contains("3rd crash like this in 7 days"), plain);
        assertFalse(plain.contains("Stuck"), plain);
    }

    @Test
    void recoveredSaysWhatItHadBeenStuckDoingInThePast() {
        FreezeFindings f = new FreezeFindings(GUESS, "ChestBlockEntity.dropContents", Optional.empty(),
                Optional.empty(), 20000);
        String b = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.RECOVERED, 20000), f, 0, 7).body();
        assertEquals("The server is ticking again. It had been stuck in sophisticatedstorage running "
                + "ChestBlockEntity.dropContents.", b);
        FreezeFindings none = new FreezeFindings(UNKNOWN, "", Optional.empty(), Optional.empty(), 20000);
        String n = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.RECOVERED, 20000), none, 0, 7)
                .body();
        assertEquals("The server is ticking again.", n);
    }

    @Test
    void watchdogWithoutAModNeverSaysUnknown() {
        ModGuess unknownWithFrames = new ModGuess("unknown", CrashConfidence.POSSIBLE, List.of(),
                List.of(new StackTraceElement("com.example.Thing", "work", "T.java", 1)));
        String w = CrashReportText.quickCrashAlert(T, unknownWithFrames, Optional.empty(), 0, 7, true, 60).body();
        assertFalse(w.contains("unknown"), w);
        assertTrue(w.contains("Stuck running Thing.work."), w);
        String bare = CrashReportText.quickCrashAlert(T, UNKNOWN, Optional.empty(), 0, 7, true, 60).body();
        assertFalse(bare.contains("unknown"), bare);
        assertFalse(bare.contains("Stuck"), bare);
        String r = CrashReportText.fullReport(T, StartupVerdict.Kind.CRASH,
                Optional.of(watchdogNote(unknownWithFrames, true)), Optional.empty(), List.of(), 0, 7, List.of(),
                Optional.empty());
        assertFalse(r.contains("Stuck in unknown"), r);
        assertTrue(r.contains("Stuck running Thing.work."), r);
    }

    // ---- event and placeholder values ----

    private static final ModGuess STUCK_GUESS = new ModGuess("examplemachines", CrashConfidence.LIKELY, List.of(),
            List.of(new StackTraceElement("com.example.machines.GrinderBlockEntity", "tick", "G.java", 10)));

    @Test
    void quickCrashCarriesEventAndValues() {
        Alert a = CrashReportText.quickCrashAlert(T, GUESS, Optional.of("overworld 10 64 -20"), 3, 7, false, 0);
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.CRASH), a.event());
        assertEquals("sophisticatedstorage", a.values().get("mod"));
        assertTrue(a.values().get("cause").contains("sophisticatedstorage"), a.values().toString());
        assertEquals("overworld 10 64 -20", a.values().get("where"));
        assertTrue(a.values().get("repeats").contains("3rd crash like this in 7 days"), a.values().toString());
        Alert bare = CrashReportText.quickCrashAlert(T, UNKNOWN, Optional.empty(), 0, 7, false, 0);
        assertFalse(bare.values().containsKey("mod"));
        assertFalse(bare.values().containsKey("where"));
        assertFalse(bare.values().containsKey("repeats"));
        assertTrue(bare.values().containsKey("cause"));
    }

    @Test
    void watchdogEventHasSeconds() {
        Alert a = CrashReportText.quickCrashAlert(T, STUCK_GUESS, Optional.empty(), 2, 7, true, 61);
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.WATCHDOG), a.event());
        assertEquals("61", a.values().get("seconds"));
        assertEquals("Stuck in examplemachines running GrinderBlockEntity.tick.", a.values().get("stuck"));
        assertTrue(a.values().get("repeats").contains("freeze"), a.values().toString());
    }

    @Test
    void freezeKindsMapToEvents() {
        FreezeFindings f = new FreezeFindings(STUCK_GUESS, "Grinder.tick", Optional.empty(), Optional.of("Alex"), 20_000);
        Alert frozen = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.FROZEN, 20_000), f, 2, 7);
        Alert still = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.STILL_FROZEN, 60_000), f, 0, 7);
        Alert rec = CrashReportText.freezeAlert(T, new FreezeEvent(FreezeEvent.Kind.RECOVERED, 20_000), f, 0, 7);
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.FROZEN), frozen.event());
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STILL_FROZEN), still.event());
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.RECOVERED), rec.event());
        assertEquals("20", frozen.values().get("seconds"));
        assertEquals("60", still.values().get("seconds"));
        assertTrue(frozen.values().get("stuck").startsWith("Stuck in examplemachines"), frozen.values().toString());
        assertFalse(frozen.values().get("stuck").contains("restart"), frozen.values().toString());
        assertTrue(frozen.values().get("player").contains("Alex"), frozen.values().toString());
        assertTrue(frozen.values().containsKey("repeats"));
        assertFalse(still.values().containsKey("repeats"));
        assertFalse(rec.values().containsKey("repeats"));
        assertFalse(rec.values().containsKey("player"));
        assertTrue(rec.values().containsKey("stuck"));
    }

    @Test
    void everyStartupKindMapsToItsEvent() {
        servermultitool.core.alert.AlertEvent[] e = servermultitool.core.alert.AlertEvent.values();
        CrashNote watchdog = new CrashNote(1_000_000L, "WATCHDOG", STUCK_GUESS, Optional.empty(), Optional.empty(), false);
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STARTUP_CRASH), CrashReportText.startupAlert(T,
                StartupVerdict.Kind.CRASH, Optional.of(note(false)), Optional.empty(), 0, 7, "crash-1.txt").event());
        Alert details = CrashReportText.startupAlert(T, StartupVerdict.Kind.CRASH, Optional.of(note(true)),
                Optional.empty(), 0, 7, "crash-1.txt");
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STARTUP_CRASH_DETAILS), details.event());
        assertEquals("crash-1.txt", details.values().get("report"));
        assertEquals("sophisticatedstorage", details.values().get("mod"));
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STARTUP_FREEZE_KILLED), CrashReportText.startupAlert(T,
                StartupVerdict.Kind.FREEZE_KILLED, Optional.of(new CrashNote(1L, "FREEZE", STUCK_GUESS, Optional.empty(),
                        Optional.empty(), false)), Optional.empty(), 0, 7, "").event());
        Alert wd = CrashReportText.startupAlert(T, StartupVerdict.Kind.CRASH, Optional.of(watchdog), Optional.empty(), 0, 7,
                "w.txt");
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STARTUP_WATCHDOG), wd.event());
        assertTrue(wd.values().get("stuck").contains("GrinderBlockEntity.tick"), wd.values().toString());
        assertFalse(CrashReportText.startupAlert(T, StartupVerdict.Kind.FREEZE_KILLED, Optional.empty(), Optional.empty(),
                0, 7, "").values().containsKey("report"), "no report file, no report value");
        Alert signs = CrashReportText.startupAlert(T, StartupVerdict.Kind.HARD_KILL_SIGNS, Optional.empty(),
                Optional.of(snap()), 0, 7, "s.txt", List.of(CrashSigns.Reason.MEMORY_FULL));
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STARTUP_HARD_KILL_SIGNS), signs.event());
        assertTrue(signs.values().get("signs").contains("memory"), signs.values().toString());
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STARTUP_HARD_KILL_QUIET), CrashReportText.startupAlert(T,
                StartupVerdict.Kind.HARD_KILL_QUIET, Optional.empty(), Optional.empty(), 0, "").event());
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.STARTUP_CLEAN), CrashReportText.startupAlert(T,
                StartupVerdict.Kind.CLEAN, Optional.empty(), Optional.empty(), 0, "").event());
    }
}
