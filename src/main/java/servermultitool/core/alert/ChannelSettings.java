package servermultitool.core.alert;

import java.util.Map;

public record ChannelSettings(boolean enabled, Severity minSeverity, Map<String, Severity> moduleOverrides) {
    public ChannelSettings {
        moduleOverrides = Map.copyOf(moduleOverrides);
    }

    public boolean accepts(Alert a) {
        return enabled && a.severity().atLeast(moduleOverrides.getOrDefault(a.moduleId(), minSeverity));
    }
}
