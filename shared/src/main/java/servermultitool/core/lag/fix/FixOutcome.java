package servermultitool.core.lag.fix;

/**
 * What applying a fix did. {@code messageKey} is the text key staff are answered with; {@code extra} is its third
 * value: the id of what was frozen, or how many mobs were left.
 */
public record FixOutcome(boolean done, int affected, String messageKey, String extra) {
    public FixOutcome(boolean done, int affected, String messageKey) {
        this(done, affected, messageKey, "");
    }
}
