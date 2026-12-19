package servermultitool.core.playtime;

import java.util.UUID;

/** Another mod that also keeps track of who is AFK, so that both agree. Nothing here throws. Server thread only. */
public interface OtherAfk {
    OtherAfk NONE = new OtherAfk() {
    };

    /** The player did something: ends their AFK there and starts its timer again. */
    default void active(UUID player) {
    }

    /** The player went AFK here; {@code timer} when they did nothing for a while, not with {@code /afk}. */
    default void gone(UUID player, boolean timer) {
    }

    default boolean isAfk(UUID player) {
        return false;
    }

    /** Whether that mod tells everyone when someone goes AFK ({@code gone}) or comes back. */
    default boolean announces(boolean gone) {
        return false;
    }

    /** Warns about settings there that let simple AFK machines count as activity. */
    default void checkSettings() {
    }
}
