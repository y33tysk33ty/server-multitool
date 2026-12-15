package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import servermultitool.core.lag.FreshItemGrace.ItemAges;
import servermultitool.core.lag.FreshItemGrace.Outcome;
import servermultitool.testutil.TestClock;

class FreshItemGraceTest {
    private static final String OW = "minecraft:overworld";
    private static final LagSettings S = LagSettings.defaults(); // grace 60 s, sustained threshold 50 ms
    private static final boolean SLOW = true;
    private static final boolean CALM = false;
    private static final ItemAges MOSTLY_FRESH = new ItemAges(900, 1000);
    private static final ItemAges MOSTLY_OLD = new ItemAges(100, 1000);

    private static Suspect suspect(Subject.Kind kind, String id, double share) {
        return new Suspect(new Subject(kind, id, "minecraft", OW, 8, 64, 8), share, Confidence.HIGH, List.of(),
                List.of(), Optional.empty(), List.of());
    }

    private static Findings findings(Suspect... s) {
        return new Findings(List.of(s), false, Set.of(), Set.of(), 90);
    }

    private static Outcome decide(LagTrigger.Reason r, boolean recheck, boolean itemsTop, ItemAges ages,
                                  boolean stillSlow, boolean anySuspect, LagSettings s) {
        return FreshItemGrace.decide(r, recheck, itemsTop, ages, stillSlow, s);
    }

    @Test
    void automaticCheckDefersWhenItemsAreTopAndMostlyFresh() {
        assertEquals(Outcome.DEFER, decide(LagTrigger.Reason.SUSTAINED, false, true, MOSTLY_FRESH, SLOW, true, S));
        assertEquals(Outcome.DEFER, decide(LagTrigger.Reason.TREND, false, true, MOSTLY_FRESH, SLOW, true, S));
    }

    @Test
    void automaticCheckAlertsWhenItemsAreMostlyOldOrNotTop() {
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.SUSTAINED, false, true, MOSTLY_OLD, SLOW, true, S));
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.SUSTAINED, false, false, MOSTLY_FRESH, SLOW, true, S));
    }

    @Test
    void manualCheckIsNeverDeferred() {
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.MANUAL, false, true, MOSTLY_FRESH, SLOW, true, S));
    }

    @Test
    void recheckNeverDefersAgain() {
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.SUSTAINED, true, true, MOSTLY_FRESH, SLOW, true, S));
    }

    @Test
    void recheckOnAHealthyServerStaysQuietEvenWithItemsOnTop() {
        assertEquals(Outcome.QUIET, decide(LagTrigger.Reason.SUSTAINED, true, true, MOSTLY_OLD, CALM, true, S));
        assertEquals(Outcome.QUIET, decide(LagTrigger.Reason.TREND, true, true, MOSTLY_FRESH, CALM, true, S));
    }

    @Test
    void recheckAlertsAboutItemsWhenStillSlow() {
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.SUSTAINED, true, true, MOSTLY_OLD, SLOW, true, S));
    }

    @Test
    void recheckAlertsAboutSomethingElseWhenServerIsStillSlow() {
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.TREND, true, false, new ItemAges(0, 0), SLOW, true, S));
    }

    @Test
    void recheckStaysQuietWhenServerIsHealthy() {
        assertEquals(Outcome.QUIET, decide(LagTrigger.Reason.SUSTAINED, true, false, new ItemAges(0, 0), CALM, true, S));
        assertEquals(Outcome.QUIET, decide(LagTrigger.Reason.TREND, true, false, new ItemAges(0, 0), CALM, false, S));
    }

    @Test
    void recheckAfterReloadToGraceZeroStillFollowsStillSlow() {
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.SUSTAINED, true, true, MOSTLY_FRESH, SLOW, true,
                withGrace(0)));
        assertEquals(Outcome.QUIET, decide(LagTrigger.Reason.SUSTAINED, true, true, MOSTLY_FRESH, CALM, true,
                withGrace(0)));
    }

    // ---- "still slow" at a re-check ----

    private final TestClock clock = new TestClock();
    private final TickHealth health = new TickHealth(clock);

    private void ticks(long millis, double mspt) {
        for (long t = 0; t < millis; t += 50) {
            clock.advance(Duration.ofMillis(Math.max(50, Math.round(mspt))));
            health.recordTick(Math.round(mspt * 1_000_000));
        }
    }

    @Test
    void stillSlowWhenTheSustainedConditionStillHolds() {
        ticks(11_000, 100);
        assertTrue(FreshItemGrace.stillSlow(LagTrigger.Reason.SUSTAINED, health, 5.0, S));
    }

    @Test
    void stillSlowWhenTheRunsAverageIsAtLeastHalfTheThreshold() {
        ticks(11_000, 10);
        assertTrue(FreshItemGrace.stillSlow(LagTrigger.Reason.SUSTAINED, health, 25.0, S));
        assertFalse(FreshItemGrace.stillSlow(LagTrigger.Reason.SUSTAINED, health, 24.9, S));
        assertFalse(FreshItemGrace.stillSlow(LagTrigger.Reason.TREND, health, 24.9, S));
    }

    /** A trend between trendMinMspt (20) and half the sustained threshold (25) still counts as slow for TREND. */
    @Test
    void stillSlowWhenTheTrendStillHoldsBelowHalfTheThreshold() {
        long start = clock.millis();
        while (TrendDetector.detect(health.buckets(), S).isEmpty()) {
            double minutes = (clock.millis() - start) / 60_000.0;
            assertTrue(minutes < 40, "trend never formed");
            ticks(1_000, 2 + 1.9 * minutes);
        }
        assertTrue(FreshItemGrace.stillSlow(LagTrigger.Reason.TREND, health, 22.0, S));
        assertFalse(FreshItemGrace.stillSlow(LagTrigger.Reason.SUSTAINED, health, 22.0, S));
    }

    @Test
    void graceZeroTurnsDeferringOff() {
        LagSettings off = withGrace(0);
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.SUSTAINED, false, true, MOSTLY_FRESH, SLOW, true, off));
        assertFalse(FreshItemGrace.isFresh(0, 0));
        assertFalse(FreshItemGrace.showNote(0, true, MOSTLY_FRESH));
    }

    @Test
    void exactlyHalfIsNotMostlyFresh() {
        assertFalse(new ItemAges(500, 1000).mostlyFresh());
        assertTrue(new ItemAges(501, 1000).mostlyFresh());
        assertFalse(new ItemAges(0, 0).mostlyFresh());
        assertEquals(Outcome.ALERT, decide(LagTrigger.Reason.SUSTAINED, false, true, new ItemAges(1, 2), SLOW, true, S));
        assertEquals(Outcome.DEFER, decide(LagTrigger.Reason.SUSTAINED, false, true, new ItemAges(2, 3), SLOW, true, S));
    }

    @Test
    void freshMeansAgeUnderTheGraceAndNegativeAgesAreNotFresh() {
        assertTrue(FreshItemGrace.isFresh(0, 60));
        assertTrue(FreshItemGrace.isFresh(60 * 20 - 1, 60));
        assertFalse(FreshItemGrace.isFresh(60 * 20, 60));
        assertFalse(FreshItemGrace.isFresh(-32768, 60)); // never despawns
        assertFalse(FreshItemGrace.isFresh(-6000, 60)); // extended lifetime
    }

    @Test
    void noteShowsOnlyForMostlyFreshItemsOnTop() {
        assertTrue(FreshItemGrace.showNote(60, true, MOSTLY_FRESH));
        assertFalse(FreshItemGrace.showNote(60, true, MOSTLY_OLD));
        assertFalse(FreshItemGrace.showNote(60, false, MOSTLY_FRESH));
    }

    @Test
    void itemAndOrbLinesCountAsItemsOnTop() {
        Map<Subject, Long> none = Map.of();
        assertTrue(FreshItemGrace.itemsAreTop(findings(suspect(Subject.Kind.ENTITY_TYPE, Category.ITEM_TYPE, 60)), none));
        assertTrue(FreshItemGrace.itemsAreTop(findings(suspect(Subject.Kind.ENTITY, Category.XP_ORB_TYPE, 60)), none));
        assertFalse(FreshItemGrace.itemsAreTop(findings(suspect(Subject.Kind.ENTITY_TYPE, "minecraft:zombie", 60)),
                none));
        assertFalse(FreshItemGrace.itemsAreTop(findings(), none));
    }

    @Test
    void topSkipsTheModTotalLikeTheAlertDoes() {
        Suspect mod = new Suspect(new Subject(Subject.Kind.MOD, "minecraft", "minecraft", "", 0, 0, 0), 70,
                Confidence.HIGH, List.of(), List.of(), Optional.empty(), List.of());
        assertTrue(FreshItemGrace.itemsAreTop(findings(mod, suspect(Subject.Kind.ENTITY_TYPE, Category.ITEM_TYPE, 60)),
                Map.of()));
    }

    @Test
    void chunkCountsAsItemsWhenMoreThanHalfOfItsCostIsItemsAndOrbs() {
        Map<Subject, Long> totals = new HashMap<>();
        totals.put(new Subject(Subject.Kind.ENTITY, Category.ITEM_TYPE, "minecraft", OW, 1, 64, 1), 40L);
        totals.put(new Subject(Subject.Kind.ENTITY, Category.XP_ORB_TYPE, "minecraft", OW, 2, 64, 2), 20L);
        totals.put(new Subject(Subject.Kind.BLOCK_ENTITY, "minecraft:hopper", "minecraft", OW, 3, 64, 3), 39L);
        // another chunk: never counted
        totals.put(new Subject(Subject.Kind.BLOCK_ENTITY, "minecraft:hopper", "minecraft", OW, 40, 64, 40), 999L);
        Findings f = findings(suspect(Subject.Kind.CHUNK, "chunk", 50));
        assertTrue(FreshItemGrace.itemsAreTop(f, totals));
        totals.put(new Subject(Subject.Kind.BLOCK_ENTITY, "minecraft:furnace", "minecraft", OW, 4, 64, 4), 21L);
        assertFalse(FreshItemGrace.itemsAreTop(f, totals)); // 60 of 120: exactly half is not "mostly"
    }

    private static LagSettings withGrace(int seconds) {
        LagSettings d = LagSettings.defaults();
        return new LagSettings(d.sustainedMsptThreshold(), d.sustainedSeconds(), d.trendWindowMinutes(),
                d.trendDropTps(), d.trendRiseMspt(), d.trendMinMspt(), d.investigationSeconds(), d.cooldownMinutes(),
                d.snapshotIntervalMinutes(), d.criticalTps(), d.criticalSharePercent(), d.fixTokenMinutes(),
                d.cullLeave(), d.protectedEntityTypes(), seconds);
    }
}
