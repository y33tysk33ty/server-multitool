package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.PlaceRule.BucketChange;

class PlaceRuleTest {
    private static final String WATER = "minecraft:water";
    private static final String LAVA = "minecraft:lava";
    private static final boolean POUR = false;
    private static final boolean SCOOP = true;

    // ---- placements ----

    @Test
    void blockFromTheItemInHandIsRecorded() {
        // a block, a second slab, seeds, redstone, a door or bed half
        assertTrue(PlaceRule.isRecordedPlace(false, true));
    }

    @Test
    void fireIsRecorded() {
        assertTrue(PlaceRule.isRecordedPlace(true, false));
    }

    @Test
    void changeByAnotherItemIsNotRecorded() {
        // stripping a log, tilling, paths, lighting a campfire, bone meal growing grass or a tree
        assertFalse(PlaceRule.isRecordedPlace(false, false));
    }

    // ---- pouring ----

    @Test
    void pouringIntoAirIsAFluidPlace() {
        assertEquals(BucketChange.PLACE_FLUID, PlaceRule.bucketChange(POUR, "", false, WATER, true, true, false));
    }

    @Test
    void waterloggingIsAFluidPlace() {
        assertEquals(BucketChange.PLACE_FLUID, PlaceRule.bucketChange(POUR, "", false, WATER, true, false, false));
    }

    @Test
    void pouringOverFlowingWaterIsAFluidPlace() {
        assertEquals(BucketChange.PLACE_FLUID, PlaceRule.bucketChange(POUR, WATER, false, WATER, true, false, false));
    }

    @Test
    void pouringLavaOverAWaterSourceIsAFluidPlace() {
        assertEquals(BucketChange.PLACE_FLUID, PlaceRule.bucketChange(POUR, WATER, true, LAVA, true, false, false));
    }

    @Test
    void flowingLevelChangeIsNothing() {
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(POUR, WATER, false, WATER, false, false, false));
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(SCOOP, WATER, false, WATER, false, false, false));
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(POUR, "", false, WATER, false, true, false));
    }

    @Test
    void sameSourceStillThereIsNothing() {
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(POUR, WATER, true, WATER, true, false, false));
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(SCOOP, WATER, true, WATER, true, false, false));
    }

    @Test
    void pouringNeverBreaks() {
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(POUR, WATER, true, "", false, false, true));
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(POUR, "", false, "", false, false, true));
    }

    // ---- scooping ----

    @Test
    void scoopingASourceIsAFluidBreak() {
        assertEquals(BucketChange.BREAK_FLUID, PlaceRule.bucketChange(SCOOP, WATER, true, "", false, false, true));
    }

    @Test
    void scoopingFromAWaterloggedBlockIsAFluidBreak() {
        assertEquals(BucketChange.BREAK_FLUID, PlaceRule.bucketChange(SCOOP, WATER, true, "", false, false, false));
    }

    @Test
    void scoopingASolidBlockIsABlockBreak() {
        // powder snow
        assertEquals(BucketChange.BREAK_BLOCK, PlaceRule.bucketChange(SCOOP, "", false, "", false, false, true));
    }

    @Test
    void scoopingNeverPlaces() {
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(SCOOP, "", false, WATER, true, true, false));
    }

    @Test
    void nothingChangedIsNone() {
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(SCOOP, "", false, "", false, true, true));
        assertEquals(BucketChange.NONE, PlaceRule.bucketChange(POUR, "", false, "", false, false, false));
    }
}
