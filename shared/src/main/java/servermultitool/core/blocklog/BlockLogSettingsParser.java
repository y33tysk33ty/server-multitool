package servermultitool.core.blocklog;

import servermultitool.core.config.SectionReader;
import servermultitool.core.module.ModuleSettingsParser;

/** Reads {@link BlockLogSettings} from {@code block-log.json}; bad values fall back with one warning. */
public final class BlockLogSettingsParser implements ModuleSettingsParser<BlockLogSettings> {
    @Override
    public BlockLogSettings read(SectionReader r) {
        return BlockLogSettings.read(r);
    }
}
