package servermultitool.core.module;

import java.util.Optional;
import servermultitool.core.config.SmtSettings;

public interface SmtModule {
    String id();

    /**
     * Called for enabled modules when the server is about to start (before the worlds load), with the same
     * context {@link #start} gets later. Most modules do not need it.
     */
    default void onServerAboutToStart(ModuleContext ctx) throws Exception {
    }

    void start(ModuleContext ctx) throws Exception;

    void stop();

    /** How to read this module's own settings section; empty when it has none. */
    default Optional<ModuleSettingsParser<?>> settingsParser() {
        return Optional.empty();
    }

    /** Called on a running module after the settings were reloaded. */
    default void onSettingsReloaded(SmtSettings s) {
    }
}
