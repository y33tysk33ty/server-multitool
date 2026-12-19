package servermultitool.core.blocklog;

import java.util.UUID;

/**
 * Who or what caused a logged event. The key is a player UUID string, or {@code #<cause>} for
 * non-player causes such as {@code #tnt}, {@code #creeper} or a fake player's name.
 */
public record Actor(String key, String display) {
    /** Key of a creeper blast with no target player. */
    static final String CREEPER_KEY = "#creeper";
    /** Display prefix of a creeper blast credited to its target (searched by {@code player:#creeper}). */
    static final String CREEPER_TARGETING = "creeper (targeting ";
    private static final String TARGETING_CLOSE = ")";

    public static Actor player(UUID uuid, String name) {
        return new Actor(uuid.toString(), name);
    }

    public static Actor cause(String what) {
        return new Actor("#" + what, what);
    }

    /** A creeper blast credited to the player it was chasing; stored under that player's key. */
    public static Actor creeperTargeting(UUID uuid, String name) {
        return new Actor(uuid.toString(), CREEPER_TARGETING + name + TARGETING_CLOSE);
    }

    // Relies on CREEPER_TARGETING (the shared creeper display prefix) to spot the creeper-targeting actor.
    /** True only when the player did this themselves (not a creeper that was targeting them). */
    public boolean isPlayer() {
        return !key.startsWith("#") && !display.startsWith(CREEPER_TARGETING);
    }
}
