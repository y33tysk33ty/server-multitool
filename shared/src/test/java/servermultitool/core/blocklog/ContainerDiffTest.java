package servermultitool.core.blocklog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContainerDiffTest {

    @Test
    void movingItemsOutGivesNegativeDelta() {
        Map<String, Integer> before = Map.of("minecraft:diamond", 32);
        Map<String, Integer> after = Map.of();
        assertEquals(Map.of("minecraft:diamond", -32), ContainerDiff.between(before, after));
    }

    @Test
    void shufflingBetweenSlotsGivesNoChange() {
        Map<String, Integer> same = Map.of("minecraft:stone", 64, "minecraft:apple", 3);
        assertTrue(ContainerDiff.between(same, same).isEmpty());
    }

    @Test
    void putAndTakeGivePerItemDeltasSortedByItemId() {
        Map<String, Integer> before = Map.of("minecraft:dirt", 3);
        Map<String, Integer> after = Map.of("minecraft:oak_log", 5);
        Map<String, Integer> diff = ContainerDiff.between(before, after);
        assertEquals(Map.of("minecraft:dirt", -3, "minecraft:oak_log", 5), diff);
        assertEquals(List.of("minecraft:dirt", "minecraft:oak_log"), List.copyOf(diff.keySet()));
    }

    @Test
    void betweenResultIsUnmodifiable() {
        Map<String, Integer> diff = ContainerDiff.between(Map.of(), Map.of("minecraft:stone", 1));
        assertThrows(UnsupportedOperationException.class, () -> diff.put("minecraft:x", 1));
    }
}
