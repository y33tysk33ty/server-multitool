package servermultitool.core.activity;

public enum ActivityType {
    BLOCK_PLACE,
    BLOCK_BREAK,
    USE_BLOCK,
    USE_ENTITY,
    OPEN_CONTAINER,
    USE_ITEM,
    ATTACK_ENTITY,
    CHANGE_DIMENSION,
    LOGIN,
    LOGOUT,
    POSITION;

    /** True for the first seven types: things a player did to the world, not movement or session events. */
    public boolean isInteraction() {
        return ordinal() <= ATTACK_ENTITY.ordinal();
    }
}
