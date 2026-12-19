package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import servermultitool.core.alert.Alert;
import servermultitool.core.alert.Severity;
import servermultitool.core.alert.SuggestedFix;
import servermultitool.core.text.Texts;

class LagReportTest {
    private static final Texts T = Texts.loadDefault();

    private static Suspect hopper(List<String> players, Optional<String> last) {
        Subject s = new Subject(Subject.Kind.BLOCK_ENTITY, "minecraft:hopper", "minecraft", "minecraft:overworld", 10, 64, -20);
        return new Suspect(s, 42.5, Confidence.HIGH, List.of(), players, last, List.of());
    }

    private static Findings findings(List<Suspect> suspects, boolean spread, Set<MemoryFinding> mem, Set<Subject.Kind> nm) {
        return new Findings(suspects, spread, mem, nm, 80);
    }

    private static String report(Findings f, boolean spark) {
        return LagReport.reportText(T, LagTrigger.Reason.SUSTAINED, Severity.WARNING, Optional.empty(), 14.2, 70.5, f,
                List.of(), spark, 0L);
    }

    @Test
    void suspectLineHasModPlaceShareConfidence() {
        String r = report(findings(List.of(hopper(List.of(), Optional.empty())), false, Set.of(), Set.of()), false);
        assertTrue(r.contains("1: machine minecraft:hopper (mod minecraft, at Overworld 10/64/-20), 42.5% of tick time. Confidence: high."), r);
        assertTrue(r.contains("1970-01-01 00:00:00"), r);
        assertFalse(r.contains("lag."), r);
    }

    @Test
    void playersShownAsNearbyNotBlamed() {
        String r = report(findings(List.of(hopper(List.of("Sam", "Alex"), Optional.of("Sam"))), false, Set.of(), Set.of()), false);
        assertTrue(r.contains("Sam, Alex"), r);
        assertTrue(r.contains("(nearby, not blamed)"), r);
    }

    @Test
    void sparkHintOnlyWhenSparkPresent() {
        Findings f = findings(List.of(), false, Set.of(), Set.of());
        assertFalse(report(f, false).contains("/spark profiler"));
        assertTrue(report(f, true).contains("For a deeper look, run /spark profiler."));
    }

    @Test
    void memoryFindingNamesNativeSuspect() {
        Subject mod = new Subject(Subject.Kind.MOD_HANDLER, "create", "create", "", 0, 0, 0);
        Suspect s = new Suspect(mod, 20, Confidence.LOW, List.of(), List.of(), Optional.empty(), List.of());
        String r = report(findings(List.of(s), false, Set.of(MemoryFinding.OUTSIDE_JAVA_GROWTH), Set.of()), false);
        assertTrue(r.contains("The server's memory outside Java keeps growing, likely from a mod's native code. Likely suspect: create."), r);
        String r2 = report(findings(List.of(), false, Set.of(MemoryFinding.JAVA_MEMORY_PRESSURE), Set.of()), false);
        assertTrue(r2.contains("A restart will help for now."), r2);
    }

    @Test
    void spreadOutSaysSo() {
        String r = report(findings(List.of(), true, Set.of(), Set.of(Subject.Kind.ENTITY)), false);
        assertTrue(r.contains("spread out"), r);
        assertTrue(r.contains("Not measured this time: mob."), r);
    }

    private static Findings withKinds(Set<Subject.Kind> missing, Set<Subject.Kind> unconfirmed,
                                      Set<Subject.Kind> notTicking) {
        return new Findings(List.of(), false, Set.of(), missing, unconfirmed, notTicking, 80, 0);
    }

    @Test
    void idleKindsAreWordedAsNothingTickingNotAsAFailure() {
        String r = report(withKinds(Set.of(), Set.of(), Set.of(Subject.Kind.BLOCK_ENTITY, Subject.Kind.ENTITY)), false);
        assertTrue(r.contains("Nothing of this kind was ticking this time: machine, mob."), r);
        assertFalse(r.contains("Not measured"), r);
    }

    @Test
    void missingHookIsWordedAsCouldNotBeMeasured() {
        String r = report(withKinds(Set.of(Subject.Kind.MOD_HANDLER), Set.of(), Set.of()), false);
        assertTrue(r.contains("Not measured this time: mod's own per-tick work. The measurement could not be taken."), r);
        assertFalse(r.contains("Nothing of this kind"), r);
    }

    @Test
    void unconfirmedKindsSayEitherCaseMayApply() {
        String r = report(withKinds(Set.of(), Set.of(Subject.Kind.ENTITY), Set.of()), false);
        assertTrue(r.contains("Nothing was seen ticking: mob."), r);
        assertTrue(r.contains("none were ticking, or the measurement is not working"), r);
    }

    @Test
    void gameCounterFallbackIsSaidInTheReport() {
        Findings f = findings(List.of(), false, Set.of(), Set.of());
        String r = LagReport.reportText(T, LagTrigger.Reason.SUSTAINED, Severity.WARNING, Optional.empty(), 14.2, 70.5,
                f, List.of(), false, 0L, true);
        assertTrue(r.contains("Tick time comes from the game's own counter, so work mods do at the end of a tick may be missing."), r);
        assertFalse(report(f, false).contains("game's own counter"));
    }

    @Test
    void alertDedupeKeyAndLocation() {
        Findings f = findings(List.of(hopper(List.of(), Optional.empty())), false, Set.of(), Set.of());
        Alert a = LagReport.alert(T, LagTrigger.Reason.TREND, Severity.WARNING, f, Optional.empty(), Optional.of("r.txt"),
                s -> List.of(new SuggestedFix("do it")));
        assertEquals("lag_detective", a.moduleId());
        assertEquals("lag:TREND:minecraft:hopper", a.dedupeKey());
        assertEquals("minecraft:overworld", a.location().orElseThrow().dimension());
        assertEquals(64, a.location().orElseThrow().y());
        assertEquals(1, a.fixes().size());
        assertEquals("Server is getting slower", a.title());
        assertTrue(a.body().contains("42.5%"), a.body());
        Alert none = LagReport.alert(T, LagTrigger.Reason.MANUAL, Severity.INFO, findings(List.of(), false, Set.of(), Set.of()),
                Optional.empty(), Optional.empty(), s -> List.of());
        assertEquals("lag:MANUAL:none", none.dedupeKey());
        assertTrue(none.location().isEmpty());
    }

    @Test
    void chunkSuspectReadsOnce() {
        Subject c = new Subject(Subject.Kind.CHUNK, "chunk", "", "minecraft:the_nether", 7 * 16 + 8, 0, -22 * 16 + 8);
        Suspect s = new Suspect(c, 25, Confidence.MEDIUM, List.of(), List.of(), Optional.empty(), List.of());
        String r = report(findings(List.of(s), false, Set.of(), Set.of()), false);
        assertTrue(r.contains("chunk 7, -22 in the Nether"), r);
        assertFalse(r.contains("chunk chunk"), r);
    }

    @Test
    void growthUsesTextKey() {
        Subject s = new Subject(Subject.Kind.ENTITY_TYPE, "minecraft:zombie", "minecraft", "", 0, 0, 0);
        Suspect sp = new Suspect(s, 25, Confidence.LOW, List.of(new Growth("minecraft:zombie", Optional.empty(), 10, 400, 5)),
                List.of(), Optional.empty(), List.of());
        String r = report(findings(List.of(sp), false, Set.of(), Set.of()), false);
        assertTrue(r.contains("minecraft:zombie: 10 → 400 in 5 min"), r);
        assertFalse(r.contains("->"), r);
    }

    @Test
    void trendLineSaysWhatMoved() {
        Findings f = findings(List.of(), false, Set.of(), Set.of());
        String byTicks = LagReport.reportText(T, LagTrigger.Reason.TREND, Severity.WARNING,
                Optional.of(new TrendDetector.Trend(TrendDetector.Measure.MSPT, 4.25, 31.5, 30)), 20, 31, f, List.of(),
                false, 0L);
        assertTrue(byTicks.contains("Each tick got slower: from 4.3 ms to 31.5 ms over 30 minutes."), byTicks);
        String bySpeed = LagReport.reportText(T, LagTrigger.Reason.TREND, Severity.WARNING,
                Optional.of(new TrendDetector.Trend(TrendDetector.Measure.TPS, 19.5, 15, 30)), 15, 66, f, List.of(),
                false, 0L);
        assertTrue(bySpeed.contains("Speed fell from 19.5 to 15.0 ticks per second over 30 minutes."), bySpeed);
    }

    @Test
    void noProfilerJargon() {
        Subject mod = new Subject(Subject.Kind.MOD_HANDLER, SuspectRanker.UNSPLIT_ID, "", "", 0, 0, 0);
        Suspect u = new Suspect(mod, 30, Confidence.MEDIUM, List.of(), List.of(), Optional.empty(), List.of());
        Findings f = findings(List.of(hopper(List.of("Sam"), Optional.of("Sam")), u), true,
                Set.of(MemoryFinding.JAVA_MEMORY_PRESSURE), Set.of(Subject.Kind.CHUNK));
        String r = LagReport.reportText(T, LagTrigger.Reason.TREND, Severity.WARNING,
                Optional.of(new TrendDetector.Trend(TrendDetector.Measure.TPS, 20, 15, 10)), 15, 66, f,
                List.of(new Growth("minecraft:zombie", Optional.of(new ChunkRef("minecraft:overworld", 1, 2)), 10, 400, 5)), true, 0L)
                .toLowerCase();
        for (String bad : List.of("nanos", "mspt", "stack", "sampler")) {
            assertFalse(r.contains(bad), bad + " in " + r);
        }
        assertTrue(r.contains("could not be split by mod"));
        assertTrue(r.contains("minecraft:zombie"));
    }

    private static Suspect suspect(Subject s, double share, List<Growth> growth) {
        return new Suspect(s, share, Confidence.MEDIUM, growth, List.of(), Optional.empty(), List.of());
    }

    @Test
    void growthLinesUsePlainWords() {
        Growth items = new Growth("ITEMS", Optional.of(new ChunkRef("minecraft:overworld", 127, 125)), 0, 23150, 25);
        Growth mek = new Growth(Growth.BLOCK_ENTITIES_PREFIX + "mekanism", Optional.empty(), 0, 1024, 25);
        Growth chunks = new Growth(Growth.LOADED_CHUNKS_PREFIX + "minecraft:the_nether", Optional.empty(), 1000, 1300, 30);
        Growth zombies = new Growth("minecraft:zombie", Optional.empty(), 10, 400, 5);
        Growth orbs = new Growth("XP_ORBS", Optional.of(new ChunkRef("mymod:sky", -3, 4)), 0, 500, 10);
        Subject chunk = new Subject(Subject.Kind.CHUNK, "chunk", "", "minecraft:overworld", 127 * 16 + 8, 0, 125 * 16 + 8);
        Findings f = findings(List.of(suspect(chunk, 60, List.of(items))), false, Set.of(), Set.of());
        String r = LagReport.reportText(T, LagTrigger.Reason.SUSTAINED, Severity.CRITICAL, Optional.empty(), 18, 54, f,
                List.of(items, mek, chunks, zombies, orbs), false, 0L);
        assertTrue(r.contains("What grew: Dropped items in the Overworld chunk 127, 125: 0 → 23,150 in 25 min"), r);
        assertTrue(r.contains("- Dropped items in the Overworld chunk 127, 125: 0 → 23,150 in 25 min"), r);
        assertTrue(r.contains("- Machines (block entities) from mod mekanism: 0 → 1,024 in 25 min"), r);
        assertTrue(r.contains("- Loaded chunks in the Nether: 1,000 → 1,300 in 30 min"), r);
        assertTrue(r.contains("- Entities of type minecraft:zombie: 10 → 400 in 5 min"), r);
        assertTrue(r.contains("- XP orbs in mymod:sky chunk -3, 4: 0 → 500 in 10 min"), r);
        for (String key : List.of("ITEMS", "BLOCK_ENTITIES", "LOADED_CHUNKS", "XP_ORBS", "/125")) {
            assertFalse(r.contains(key), key + " in " + r);
        }
    }

    @Test
    void outsideMemoryNotMeasuredOnlyWhenNoSuspectExplainsTheSlowdown() {
        Set<MemoryFinding> nm = Set.of(MemoryFinding.OUTSIDE_JAVA_NOT_MEASURED);
        String sentence = "could not be measured this time";
        String clear = report(findings(List.of(hopper(List.of(), Optional.empty())), false, nm, Set.of()), false);
        assertFalse(clear.contains(sentence), clear);
        String spread = report(findings(List.of(hopper(List.of(), Optional.empty())), true, nm, Set.of()), false);
        assertTrue(spread.contains(sentence), spread);
        String none = report(findings(List.of(), false, nm, Set.of()), false);
        assertTrue(none.contains(sentence), none);
    }

    @Test
    void smallerItemsCountIsShown() {
        Findings f = new Findings(List.of(hopper(List.of(), Optional.empty())), false, Set.of(), Set.of(), 80, 2048);
        assertTrue(report(f, false).contains("2,048 smaller items are not shown."), report(f, false));
        assertFalse(report(findings(List.of(), false, Set.of(), Set.of()), false).contains("not shown"));
    }

    @Test
    void saysWhenThingsWereTimedInGroups() {
        String sentence = "too many to time one by one";
        Findings f = new Findings(List.of(hopper(List.of(), Optional.empty())), false, Set.of(), Set.of(), Set.of(),
                Set.of(), 80, 5, true);
        assertTrue(report(f, false).contains(sentence), report(f, false));
        assertTrue(report(f.withSuspects(List.of()), false).contains(sentence));
        assertFalse(report(findings(List.of(), false, Set.of(), Set.of()), false).contains(sentence));
    }

    @Test
    void healthyCheckSaysSoAndListsBiggestCostsNotCauses() {
        Subject chickens = new Subject(Subject.Kind.ENTITY_TYPE, "minecraft:chicken", "minecraft", "minecraft:overworld",
                8, 0, 8);
        Findings f = findings(List.of(suspect(chickens, 10.8, List.of())), true,
                Set.of(MemoryFinding.OUTSIDE_JAVA_NOT_MEASURED), Set.of());
        String r = LagReport.reportText(T, LagTrigger.Reason.MANUAL, Severity.INFO, Optional.empty(), 20, 1.6, f,
                List.of(), false, 0L);
        assertTrue(r.contains("The server looks healthy"), r);
        assertTrue(r.contains("Biggest costs right now:"), r);
        assertFalse(r.contains("Likely causes"), r);
        assertFalse(r.contains("Confidence"), r);
        assertFalse(r.contains("spread out"), r);
        assertFalse(r.contains("could not be measured"), r);
        String slow = LagReport.reportText(T, LagTrigger.Reason.MANUAL, Severity.WARNING, Optional.empty(), 17, 40, f,
                List.of(), false, 0L);
        assertTrue(slow.contains("Likely causes, biggest first:"), slow);
        assertFalse(slow.contains("looks healthy"), slow);

        List<Suspect> asked = new java.util.ArrayList<>();
        Alert a = LagReport.alert(T, LagTrigger.Reason.MANUAL, Severity.INFO, f, Optional.empty(), Optional.empty(),
                s -> {
                    asked.add(s);
                    return List.of(new SuggestedFix("clear"));
                });
        assertEquals(List.of(), a.fixes(), "a healthy check offers no fixes");
        assertTrue(asked.isEmpty(), "no fix tokens are issued for a healthy check");
        assertEquals("Lag check: the server looks healthy", a.title());
        assertTrue(a.body().contains("Biggest cost right now: mobs/entities of type minecraft:chicken"), a.body());
        assertFalse(a.body().contains("Confidence"), a.body());
    }

    @Test
    void typeAndModLinesReadPlainly() {
        Subject hoppers = new Subject(Subject.Kind.BLOCK_ENTITY_TYPE, "minecraft:hopper", "minecraft",
                "minecraft:overworld", 127 * 16 + 8, 0, 125 * 16 + 8);
        Subject mek = new Subject(Subject.Kind.MOD, "mekanism", "mekanism", "", 0, 0, 0);
        Findings f = findings(List.of(suspect(hoppers, 16.2, List.of()), suspect(mek, 9.5, List.of())), false, Set.of(),
                Set.of());
        String r = report(f, false);
        assertTrue(r.contains("1: all machines of type minecraft:hopper (mod minecraft, at Overworld"), r);
        assertTrue(r.contains("2: everything from this mod added up (mod mekanism), 9.5% of tick time."), r);
    }

    @Test
    void alertLeadsWithTheFirstThingThatIsNotAModTotal() {
        Subject mek = new Subject(Subject.Kind.MOD, "mekanism", "mekanism", "", 0, 0, 0);
        Findings f = findings(List.of(suspect(mek, 50, List.of()), hopper(List.of(), Optional.empty())), false, Set.of(),
                Set.of());
        Alert a = LagReport.alert(T, LagTrigger.Reason.SUSTAINED, Severity.CRITICAL, f, Optional.empty(),
                Optional.empty(), s -> List.of(new SuggestedFix("fix " + s.subject().id())));
        assertEquals("lag:SUSTAINED:minecraft:hopper", a.dedupeKey());
        assertEquals("fix minecraft:hopper", a.fixes().get(0).description());
        assertTrue(a.location().isPresent());
        Findings onlyMod = findings(List.of(suspect(mek, 50, List.of())), false, Set.of(), Set.of());
        Alert b = LagReport.alert(T, LagTrigger.Reason.SUSTAINED, Severity.CRITICAL, onlyMod, Optional.empty(),
                Optional.empty(), s -> List.of());
        assertEquals("lag:SUSTAINED:mekanism", b.dedupeKey());
    }

    @Test
    void freshItemNoteInReportAndAlertOnlyWhenAsked() {
        Subject items = new Subject(Subject.Kind.ENTITY_TYPE, "minecraft:item", "minecraft", "minecraft:overworld", 8, 0, 8);
        Suspect s = new Suspect(items, 60, Confidence.HIGH, List.of(), List.of(), Optional.empty(), List.of());
        Findings f = findings(List.of(s), false, Set.of(), Set.of());
        String note = "Most of these were dropped very recently; a player may be picking them up.";
        String with = LagReport.reportText(T, LagTrigger.Reason.MANUAL, Severity.WARNING, Optional.empty(), 14.2, 70.5,
                f, List.of(), false, 0L, false, 40);
        assertTrue(with.contains(note), with);
        String without = LagReport.reportText(T, LagTrigger.Reason.MANUAL, Severity.WARNING, Optional.empty(), 14.2,
                70.5, f, List.of(), false, 0L, false, 0);
        assertFalse(without.contains("picking them up"), without);
        Alert a = LagReport.alert(T, LagTrigger.Reason.MANUAL, Severity.WARNING, f, Optional.empty(), Optional.empty(),
                x -> List.of(), 40);
        assertTrue(a.body().contains(note), a.body());
        Alert b = LagReport.alert(T, LagTrigger.Reason.MANUAL, Severity.WARNING, f, Optional.empty(), Optional.empty(),
                x -> List.of());
        assertFalse(b.body().contains("picking them up"), b.body());
    }

    @Test
    void hotspotLineForCrashDetective() {
        String line = LagReport.hotspotLine(T, hopper(List.of("Alex"), Optional.of("Alex")));
        assertEquals("machine minecraft:hopper (mod minecraft, at Overworld 10/64/-20), 42.5% of tick time", line);
    }

    @Test
    void reasonMapsToEventAndValuesHavePercent() {
        Findings f = findings(List.of(hopper(List.of(), Optional.empty())), false, Set.of(), Set.of());
        Alert trend = LagReport.alert(T, LagTrigger.Reason.TREND, Severity.WARNING, f, Optional.empty(), Optional.of("r.txt"),
                s -> List.of());
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.LAG_TREND), trend.event());
        assertEquals("42.5", trend.values().get("percent"));
        // the same display name as Crash Detective's {mod}: the game's own code is "Minecraft itself"
        assertEquals("Minecraft itself", trend.values().get("mod"));
        Subject mek = new Subject(Subject.Kind.BLOCK_ENTITY, "mekanism:pump", "mekanism", "minecraft:overworld", 0, 0, 0);
        assertEquals("mekanism", LagReport.alert(T, LagTrigger.Reason.TREND, Severity.WARNING,
                findings(List.of(suspect(mek, 30, List.of())), false, Set.of(), Set.of()), Optional.empty(),
                Optional.empty(), s -> List.of()).values().get("mod"));
        assertEquals("r.txt", trend.values().get("report"));
        assertTrue(trend.values().get("where").contains("Overworld 10/64/-20"), trend.values().toString());
        assertFalse(trend.values().containsKey("mspt"), "no mspt given, none shown");
        Alert timed = LagReport.alert(T, LagTrigger.Reason.TREND, Severity.WARNING, f, Optional.empty(), Optional.empty(),
                s -> List.of(), 0, 58.34);
        assertEquals("58.3", timed.values().get("mspt"));
        assertFalse(LagReport.alert(T, LagTrigger.Reason.MANUAL, Severity.INFO, f, Optional.empty(), Optional.empty(),
                s -> List.of(), 0, 58.34).values().containsKey("mspt"));
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.LAG_SUSTAINED), LagReport.alert(T,
                LagTrigger.Reason.SUSTAINED, Severity.CRITICAL, f, Optional.empty(), Optional.empty(), s -> List.of()).event());
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.LAG_MANUAL), LagReport.alert(T,
                LagTrigger.Reason.MANUAL, Severity.WARNING, f, Optional.empty(), Optional.empty(), s -> List.of()).event());
        Alert healthy = LagReport.alert(T, LagTrigger.Reason.MANUAL, Severity.INFO, f, Optional.empty(), Optional.empty(),
                s -> List.of());
        assertEquals(Optional.of(servermultitool.core.alert.AlertEvent.LAG_HEALTHY), healthy.event());
        assertEquals("42.5", healthy.values().get("percent"));
        assertFalse(healthy.values().containsKey("where"));
        assertFalse(healthy.values().containsKey("report"));
        Alert none = LagReport.alert(T, LagTrigger.Reason.TREND, Severity.WARNING,
                findings(List.of(), false, Set.of(), Set.of()), Optional.empty(), Optional.empty(), s -> List.of());
        assertTrue(none.values().isEmpty(), none.values().toString());
    }

    @Test
    void saysWhenTheServerRunsAtAnotherRate() {
        Findings f = findings(List.of(), false, Set.of(), Set.of());
        String slow = LagReport.reportText(T, LagTrigger.Reason.MANUAL, Severity.INFO, Optional.empty(), 10, 12, f,
                List.of(), false, 0L, false, 0, 10);
        assertTrue(slow.contains("The server is set to 10 TPS, so limits are scaled to that."), slow);
        assertFalse(report(f, false).contains("is set to"));
    }
}
