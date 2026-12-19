package servermultitool.core.crash;

import java.util.Optional;

/** What a freeze analysis found. {@code doing} is "ClassName.method" of the top non-plumbing frame. */
public record FreezeFindings(ModGuess guess, String doing, Optional<String> where, Optional<String> nearbyPlayer,
                             long frozenMillis) { }
