package servermultitool.core.crash;

/** A freeze state change seen by the watcher. */
public record FreezeEvent(Kind kind, long frozenMillis) {
    public enum Kind { FROZEN, STILL_FROZEN, RECOVERED }
}
