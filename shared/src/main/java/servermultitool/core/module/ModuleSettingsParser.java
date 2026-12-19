package servermultitool.core.module;

import servermultitool.core.config.SectionReader;

/** Reads a module's own settings from the root of its own config file (see SettingsLoader.fileName). */
@FunctionalInterface
public interface ModuleSettingsParser<T> {
    T read(SectionReader r);
}
