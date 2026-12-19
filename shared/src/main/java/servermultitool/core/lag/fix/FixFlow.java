package servermultitool.core.lag.fix;

import java.util.Optional;
import java.util.function.Function;

/**
 * Token, then confirm, then execute. A token is only used up when the fix really runs; asking for the confirm
 * step leaves it alive. The executor is passed in so this part stays free of Minecraft classes.
 */
public final class FixFlow {
    public enum Status { EXPIRED, NEEDS_CONFIRM, EXECUTED }

    /** {@code target} is set unless expired; {@code outcome} only when executed. */
    public record Result(Status status, Optional<FixTarget> target, FixOutcome outcome) {
    }

    private final FixTokens tokens;
    private final Function<FixTarget, FixOutcome> executor;

    public FixFlow(FixTokens tokens, Function<FixTarget, FixOutcome> executor) {
        this.tokens = tokens;
        this.executor = executor;
    }

    public Result apply(String token, boolean confirmed) {
        Optional<FixTarget> peeked = tokens.peek(token);
        if (peeked.isEmpty()) {
            return new Result(Status.EXPIRED, Optional.empty(), null);
        }
        if (peeked.get().kind().needsConfirm() && !confirmed) {
            return new Result(Status.NEEDS_CONFIRM, peeked, null);
        }
        Optional<FixTarget> used = tokens.consume(token);
        if (used.isEmpty()) {
            return new Result(Status.EXPIRED, Optional.empty(), null);
        }
        return new Result(Status.EXECUTED, used, executor.apply(used.get()));
    }
}
