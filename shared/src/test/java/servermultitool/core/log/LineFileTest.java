package servermultitool.core.log;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LineFileTest {
    @TempDir
    Path temp;

    @Test
    void oneLineFlattensBreaks() {
        assertEquals("a / b / c", LineFile.oneLine(" a\nb\r\n c "));
    }

    @Test
    void oneLineCollapsesTabsAroundBreaks() {
        assertEquals("a / b", LineFile.oneLine("a\t\n\tb"));
    }

    @Test
    void appendCreatesParentsAndAppends() throws Exception {
        Path f = temp.resolve("x/y/z.log");
        LineFile.append(f, "one");
        LineFile.append(f, "two");
        assertEquals(List.of("one", "two"), Files.readAllLines(f));
    }
}
