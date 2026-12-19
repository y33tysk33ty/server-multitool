package servermultitool.core.crash;

import servermultitool.core.config.SectionReader;
import servermultitool.core.module.ModuleSettingsParser;

/** Reads {@link CrashSettings} from {@code crash-detective.json}; bad values fall back with one warning. */
public final class CrashSettingsParser implements ModuleSettingsParser<CrashSettings> {
    @Override
    public CrashSettings read(SectionReader r) {
        return CrashSettings.read(r);
    }
}
