package servermultitool.core.playtime;

import servermultitool.core.config.SectionReader;
import servermultitool.core.module.ModuleSettingsParser;

/** Reads {@link PlaytimeSettings} from {@code playtime.json}; a bad value or entry is skipped with one warning. */
public final class PlaytimeSettingsParser implements ModuleSettingsParser<PlaytimeSettings> {
    @Override
    public PlaytimeSettings read(SectionReader r) {
        return PlaytimeSettings.read(r);
    }
}
