package servermultitool.core.alert;

import java.util.Optional;

/** A suggested fix. {@code clickCommand} is used only by the in-game alert; Discord shows the description only. */
public record SuggestedFix(String description, Optional<String> clickCommand) {
    public SuggestedFix(String description) {
        this(description, Optional.empty());
    }
}
