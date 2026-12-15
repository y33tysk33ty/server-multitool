package servermultitool.core.lag.fix;

/** What applying a fix did. {@code messageKey} is the text key staff are answered with. */
public record FixOutcome(boolean done, int affected, String messageKey) {
}
