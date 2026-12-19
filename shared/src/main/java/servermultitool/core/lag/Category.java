package servermultitool.core.lag;

/** What kind of thing is counted in a chunk. */
public enum Category {
    ITEMS,
    XP_ORBS,
    MOBS,
    OTHER_ENTITIES,
    BLOCK_ENTITIES;

    public static final String ITEM_TYPE = "minecraft:item";
    public static final String XP_ORB_TYPE = "minecraft:experience_orb";

    /** The category an entity of {@code typeId} is counted in, as the snapshots count it. */
    public static Category ofEntity(String typeId, boolean mob) {
        if (ITEM_TYPE.equals(typeId)) {
            return ITEMS;
        }
        if (XP_ORB_TYPE.equals(typeId)) {
            return XP_ORBS;
        }
        return mob ? MOBS : OTHER_ENTITIES;
    }
}
