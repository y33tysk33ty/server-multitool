package servermultitool.core.playtime;

/**
 * A player's AFK state for one second. {@code timerAfk} is true when the timer, not {@code /afk}, marked them.
 * {@code activityCount} goes up with every real activity since they joined; joining itself is none.
 */
public record AfkState(boolean afk, boolean timerAfk, long activityCount) {
}
