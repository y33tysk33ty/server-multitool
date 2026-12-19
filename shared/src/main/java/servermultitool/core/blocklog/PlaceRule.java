package servermultitool.core.blocklog;

/**
 * Which block changes count as placing or breaking. Forge reports every block an item changes as a
 * placement (also stripping logs, tilling, paths, lighting a campfire, bone meal growth), so only blocks
 * the held item itself places, and fire, are kept. Buckets are not reported at all, so their effect is
 * read from the target block before and after; a bucket only ever adds or removes a source block.
 */
public final class PlaceRule {
    /** What a bucket did to the block it targeted. */
    public enum BucketChange { PLACE_FLUID, BREAK_FLUID, BREAK_BLOCK, NONE }

    private PlaceRule() {
    }

    /**
     * @param newIsFire the new block is fire (flint and steel, fire charge) and was not fire before
     * @param heldItemPlacesThatBlock the placer holds the item that places the new block (a block, a second
     *                                slab, seeds, redstone, string, either half of a door or bed)
     */
    public static boolean isRecordedPlace(boolean newIsFire, boolean heldItemPlacesThatBlock) {
        return newIsFire || heldItemPlacesThatBlock;
    }

    /**
     * Compares the targeted block before and after a bucket was used on it.
     *
     * @param scoop an empty bucket was used (pick up); false when a full bucket was poured
     * @param oldFluid the fluid there before (its block id), "" when none
     * @param oldSource the fluid there before was a source
     * @param newFluid the fluid there after (its block id), "" when none
     * @param newSource the fluid there after is a source
     */
    public static BucketChange bucketChange(boolean scoop, String oldFluid, boolean oldSource, String newFluid,
            boolean newSource, boolean oldAir, boolean newAir) {
        boolean sameSourceStays = oldSource && newSource && oldFluid.equals(newFluid);
        if (sameSourceStays) {
            return BucketChange.NONE;
        }
        if (!scoop) {
            return newSource && !newFluid.isEmpty() ? BucketChange.PLACE_FLUID : BucketChange.NONE;
        }
        if (oldSource && !oldFluid.isEmpty()) {
            return BucketChange.BREAK_FLUID;
        }
        if (oldFluid.isEmpty() && newFluid.isEmpty() && newAir && !oldAir) {
            return BucketChange.BREAK_BLOCK;
        }
        return BucketChange.NONE;
    }
}
