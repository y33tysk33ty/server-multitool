package servermultitool.core.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import servermultitool.core.config.SectionReader;
import servermultitool.core.text.Texts;

class CrashSettingsTest {
    private final List<String> warnings = new ArrayList<>();

    private CrashSettings read(String toml) {
        CommentedConfig c = new TomlParser().parse(toml);
        return new CrashSettingsParser().read(new SectionReader(c, "modules.crash_detective", warnings::add));
    }

    @Test
    void defaultsWhenSectionMissing() {
        CrashSettings s = read("");
        assertEquals(CrashSettings.DEFAULTS, s);
        assertEquals(new CrashSettings(15, 60, 60, 3, 7, 90, 50.0), s);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void badValueFallsBackWithOneWarning() {
        CrashSettings s = read("[modules.crash_detective]\nfreezeSeconds = 2\n");
        assertEquals(15, s.freezeSeconds());
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("freezeSeconds"));
    }

    @Test
    void everyKeyRoundTrips() {
        CrashSettings s = read("[modules.crash_detective]\nfreezeSeconds = 20\nstillFrozenSeconds = 90\n"
                + "snapshotIntervalSeconds = 30\ncrashFlushSeconds = 0\nrepeatWindowDays = 14\n"
                + "memoryFullPercent = 95\ncrashSignMspt = 75.5\n");
        assertEquals(new CrashSettings(20, 90, 30, 0, 14, 95, 75.5), s);
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void confidenceWordsAreInTexts() {
        Texts t = Texts.loadDefault();
        assertEquals("certain", t.get(CrashConfidence.CERTAIN.textKey()));
        assertEquals("likely", t.get(CrashConfidence.LIKELY.textKey()));
        assertEquals("possible", t.get(CrashConfidence.POSSIBLE.textKey()));
    }
}
