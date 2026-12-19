package servermultitool.core.lag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import servermultitool.core.config.SectionReader;

class LagSettingsTest {
    private final List<String> warnings = new ArrayList<>();

    private SectionReader reader(String toml) {
        CommentedConfig c = new TomlParser().parse(toml);
        return new SectionReader(c, "modules.lag_detective", warnings::add);
    }

    @Test
    void defaultsMatchSpec() {
        LagSettings s = LagSettings.read(reader(""));
        assertEquals(LagSettings.defaults(), s);
        assertEquals(new LagSettings(50, 10, 30, 3.0, 15.0, 20.0, 30, 10, 5, 15.0, 40, 10, 5, List.of(), 60), s);
        assertTrue(warnings.isEmpty());
    }

    @Test
    void badValuesFallBack() {
        LagSettings s = LagSettings.read(reader("[modules.lag_detective]\ntrendDropTps = \"lots\"\n"
                + "protectedEntityTypes = [\"#minecraft:raiders\", \"bad id!\"]\n"));
        assertEquals(3.0, s.trendDropTps());
        assertEquals(List.of("#minecraft:raiders"), s.protectedEntityTypes());
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("trendDropTps"));
        assertTrue(warnings.get(1).contains("bad id!"));
    }

    @Test
    void trendTickTimeSettingsReadAndFallBack() {
        LagSettings ok = LagSettings.read(reader("[modules.lag_detective]\ntrendRiseMspt = 8.5\ntrendMinMspt = 30.0\n"));
        assertEquals(8.5, ok.trendRiseMspt());
        assertEquals(30.0, ok.trendMinMspt());
        assertTrue(warnings.isEmpty(), warnings.toString());
        warnings.clear();
        LagSettings bad = LagSettings.read(reader("[modules.lag_detective]\ntrendRiseMspt = 0.5\ntrendMinMspt = \"x\"\n"));
        assertEquals(15.0, bad.trendRiseMspt());
        assertEquals(20.0, bad.trendMinMspt());
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("trendRiseMspt"));
        assertTrue(warnings.get(1).contains("trendMinMspt"));
    }

    @Test
    void validValuesAreKept() {
        LagSettings s = LagSettings.read(reader("[modules.lag_detective]\ncullLeave = 0\n"
                + "protectedEntityTypes = [\"minecraft:villager\", \"mod_x:some/path\"]\n"));
        assertEquals(0, s.cullLeave());
        assertEquals(List.of("minecraft:villager", "mod_x:some/path"), s.protectedEntityTypes());
        assertTrue(warnings.isEmpty());
    }

    private int grace(String value) {
        return LagSettings.read(reader("[modules.lag_detective]\nfreshItemGraceSeconds = " + value + "\n"))
                .freshItemGraceSeconds();
    }

    @Test
    void freshItemGraceReadsAndFallsBack() {
        assertEquals(60, LagSettings.defaults().freshItemGraceSeconds());
        assertEquals(0, grace("0"));
        assertEquals(600, grace("600"));
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(60, grace("601"));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("freshItemGraceSeconds"));
        warnings.clear();
        assertEquals(60, grace("-1"));
        assertEquals(60, grace("\"soon\""));
        assertEquals(2, warnings.size(), warnings.toString());
    }
}
