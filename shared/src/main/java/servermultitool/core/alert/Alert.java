package servermultitool.core.alert;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One alert. Null body/location/fixes/reportFile mean "none"; a null severity is a programming error. {@code event} is
 * the Discord event the alert belongs to (empty for log-only lines); {@code values} holds that event's placeholder
 * values by name (no braces), leaving out any value that is not known this time.
 */
public record Alert(String moduleId, Severity severity, String title, String body,
                    Optional<Location> location, List<SuggestedFix> fixes,
                    Optional<String> reportFile, String dedupeKey,
                    Optional<AlertEvent> event, Map<String, String> values) {
    /** An alert with no event and no placeholder values. */
    public Alert(String moduleId, Severity severity, String title, String body, Optional<Location> location,
                 List<SuggestedFix> fixes, Optional<String> reportFile, String dedupeKey) {
        this(moduleId, severity, title, body, location, fixes, reportFile, dedupeKey, Optional.empty(), Map.of());
    }

    public Alert {
        requireText(moduleId, "moduleId");
        Objects.requireNonNull(severity, "Alert severity must not be null");
        requireText(title, "title");
        requireText(dedupeKey, "dedupeKey");
        body = body == null ? "" : body;
        location = location == null ? Optional.empty() : location;
        fixes = fixes == null ? List.of() : List.copyOf(fixes);
        reportFile = reportFile == null ? Optional.empty() : reportFile;
        event = event == null ? Optional.empty() : event;
        values = values == null ? Map.of() : Map.copyOf(values);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
