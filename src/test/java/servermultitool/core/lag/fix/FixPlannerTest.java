package servermultitool.core.lag.fix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static servermultitool.core.lag.fix.FixKind.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import servermultitool.core.lag.Subject.Kind;

class FixPlannerTest {
    @Test
    void blockEntity() {
        assertEquals(List.of(FREEZE_BLOCK_ENTITY, FREEZE_CHUNK, TELEPORT),
                FixPlanner.fixesFor(Kind.BLOCK_ENTITY, true, "minecraft:hopper", false, 0));
    }

    @Test
    void itemAndXpOrbTypes() {
        assertEquals(List.of(CLEAR_ITEMS, TELEPORT),
                FixPlanner.fixesFor(Kind.ENTITY_TYPE, true, "minecraft:item", false, 0));
        assertEquals(List.of(CLEAR_ITEMS, TELEPORT),
                FixPlanner.fixesFor(Kind.ENTITY_TYPE, true, "minecraft:experience_orb", false, 0));
    }

    @Test
    void mobType() {
        assertEquals(List.of(CULL_MOBS, FREEZE_CHUNK, TELEPORT),
                FixPlanner.fixesFor(Kind.ENTITY_TYPE, true, "minecraft:zombie", true, 0));
        assertEquals(List.of(CULL_MOBS, FREEZE_CHUNK, TELEPORT),
                FixPlanner.fixesFor(Kind.ENTITY, true, "minecraft:zombie", true, 0));
    }

    @Test
    void otherEntityType() {
        assertEquals(List.of(FREEZE_CHUNK, TELEPORT),
                FixPlanner.fixesFor(Kind.ENTITY_TYPE, true, "minecraft:boat", false, 0));
    }

    @Test
    void chunkGroupWithFewItems() {
        assertEquals(List.of(FREEZE_CHUNK, TELEPORT),
                FixPlanner.fixesFor(Kind.CHUNK, true, "", false, 99));
    }

    @Test
    void chunkGroupWithManyItemsAddsClearItems() {
        assertEquals(List.of(FREEZE_CHUNK, TELEPORT, CLEAR_ITEMS),
                FixPlanner.fixesFor(Kind.CHUNK, true, "", false, 100));
    }

    @Test
    void modHandlerWithPositionOnlyTeleport() {
        assertEquals(List.of(TELEPORT), FixPlanner.fixesFor(Kind.MOD_HANDLER, true, "x", false, 0));
    }

    @Test
    void modHandlerWithoutPositionNone() {
        assertEquals(List.of(), FixPlanner.fixesFor(Kind.MOD_HANDLER, false, "x", false, 0));
    }

    @Test
    void blockEntityTypeLineOnlyTeleportsToItsBusiestSpot() {
        assertEquals(List.of(TELEPORT), FixPlanner.fixesFor(Kind.BLOCK_ENTITY_TYPE, true, "minecraft:hopper", false, 0));
        assertEquals(List.of(), FixPlanner.fixesFor(Kind.BLOCK_ENTITY_TYPE, false, "minecraft:hopper", false, 0));
    }

    @Test
    void modTotalLineHasNoFixes() {
        assertEquals(List.of(), FixPlanner.fixesFor(Kind.MOD, false, "mekanism", false, 0));
    }

    @Test
    void needsConfirmForClearCullAndFreezeChunk() {
        for (FixKind k : FixKind.values()) {
            assertEquals(k == CLEAR_ITEMS || k == CULL_MOBS || k == FREEZE_CHUNK, k.needsConfirm(), k.name());
        }
    }
}
