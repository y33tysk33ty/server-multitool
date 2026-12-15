package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import servermultitool.core.blocklog.ContentsHash.Slot;

class ContentsHashTest {
    private static final Position P = new Position("w", 1, 2, 3);
    private static final Slot DIAMONDS = new Slot("minecraft:diamond", null, 5);
    private static final Slot SWORD = new Slot("minecraft:diamond_sword", "{Damage:0}", 1);

    @Test
    void sameContentsGiveTheSameHash() {
        List<Slot> again = new ArrayList<>(List.of(new Slot("minecraft:diamond", null, 5), Slot.EMPTY,
                new Slot("minecraft:diamond_sword", "{Damage:0}", 1)));
        assertEquals(ContentsHash.of(List.of(DIAMONDS, Slot.EMPTY, SWORD)), ContentsHash.of(again));
        assertFalse(ContentsHash.of(again).isEmpty());
    }

    @Test
    void countSlotOrderTagAndSizeAllMatter() {
        String base = ContentsHash.of(List.of(DIAMONDS, Slot.EMPTY, SWORD));
        assertNotEquals(base, ContentsHash.of(List.of(new Slot("minecraft:diamond", null, 4), Slot.EMPTY, SWORD)));
        assertNotEquals(base, ContentsHash.of(List.of(SWORD, Slot.EMPTY, DIAMONDS)));
        assertNotEquals(base, ContentsHash.of(List.of(DIAMONDS, Slot.EMPTY,
                new Slot("minecraft:diamond_sword", "{Damage:3}", 1))));
        assertNotEquals(base, ContentsHash.of(List.of(DIAMONDS, Slot.EMPTY, SWORD, Slot.EMPTY)));
        // a hopper moving one diamond to another slot changes the hash too
        assertNotEquals(base, ContentsHash.of(List.of(new Slot("minecraft:diamond", null, 4),
                new Slot("minecraft:diamond", null, 1), SWORD)));
    }

    @Test
    void emptyTagIsNoTagAndEmptySlotsAreAlike() {
        assertEquals(ContentsHash.of(List.of(new Slot("minecraft:diamond", "", 5))),
                ContentsHash.of(List.of(DIAMONDS)));
        assertEquals(ContentsHash.of(List.of(new Slot("minecraft:air", null, 0))), ContentsHash.of(List.of(Slot.EMPTY)));
        assertEquals(ContentsHash.of(List.of(new Slot("minecraft:stone", null, 0))),
                ContentsHash.of(List.of(Slot.EMPTY)));
    }

    @Test
    void textCannotBleedAcrossFields() {
        assertNotEquals(ContentsHash.of(List.of(new Slot("a", "b|1", 1))), ContentsHash.of(List.of(new Slot("a|b", "1", 1))));
    }

    @Test
    void anEmptyContainerIsNotTheSameAsNoContainer() {
        assertNotEquals(ContentsHash.NONE, ContentsHash.of(List.of()));
        assertNotEquals(ContentsHash.NONE, ContentsHash.of(List.of(Slot.EMPTY)));
    }

    @Test
    void checkCountsWhatTheRollbackLeftOrWhatWasThereBeforeAsUnchanged() {
        String before = ContentsHash.of(List.of(DIAMONDS));
        String left = ContentsHash.of(List.of(Slot.EMPTY));
        ContentsHash.Check c = new ContentsHash.Check(P, before, left);
        assertTrue(c.unchanged(left), "as the rollback left it");
        assertTrue(c.unchanged(before), "already put back by an earlier undo that stopped");
        assertFalse(c.unchanged(ContentsHash.of(List.of(SWORD))), "a hopper or pipe changed it since");
        assertFalse(c.unchanged(ContentsHash.NONE), "the container is gone");
    }
}
