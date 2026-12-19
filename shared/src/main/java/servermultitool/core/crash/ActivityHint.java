package servermultitool.core.crash;

import java.util.Optional;

/** Where and near whom something recently happened, from the activity history. Never blame. */
public record ActivityHint(Optional<String> where, Optional<String> player) { }
