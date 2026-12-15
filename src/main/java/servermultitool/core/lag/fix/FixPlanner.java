package servermultitool.core.lag.fix;

import java.util.List;
import servermultitool.core.lag.Subject;

/** Decides which one-click fixes a suspect is offered. */
public final class FixPlanner {
    private static final String ITEM = "minecraft:item";
    private static final String XP_ORB = "minecraft:experience_orb";
    private static final int CLEAR_ITEMS_THRESHOLD = 100;

    private FixPlanner() {}

    public static List<FixKind> fixesFor(Subject.Kind kind, boolean hasPosition, String typeId,
                                         boolean typeIsMob, int itemsAndOrbsInChunk) {
        return switch (kind) {
            case BLOCK_ENTITY -> List.of(FixKind.FREEZE_BLOCK_ENTITY, FixKind.FREEZE_CHUNK, FixKind.TELEPORT);
            case ENTITY, ENTITY_TYPE -> {
                if (ITEM.equals(typeId) || XP_ORB.equals(typeId)) {
                    yield List.of(FixKind.CLEAR_ITEMS, FixKind.TELEPORT);
                }
                if (typeIsMob) {
                    yield List.of(FixKind.CULL_MOBS, FixKind.FREEZE_CHUNK, FixKind.TELEPORT);
                }
                yield List.of(FixKind.FREEZE_CHUNK, FixKind.TELEPORT);
            }
            case CHUNK -> itemsAndOrbsInChunk >= CLEAR_ITEMS_THRESHOLD
                    ? List.of(FixKind.FREEZE_CHUNK, FixKind.TELEPORT, FixKind.CLEAR_ITEMS)
                    : List.of(FixKind.FREEZE_CHUNK, FixKind.TELEPORT);
            // type-wide and mod-wide lines: no freezing one thing; a type line can take staff to its busiest chunk
            case MOD_HANDLER, BLOCK_ENTITY_TYPE -> hasPosition ? List.of(FixKind.TELEPORT) : List.of();
            case MOD -> List.of();
        };
    }
}
