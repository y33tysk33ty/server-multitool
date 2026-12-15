package servermultitool.core.log;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Shared helpers for append-only one-line-per-entry log files. */
public final class LineFile {
    private LineFile() {
    }

    /** Collapses line breaks into " / " so an entry stays on one line. */
    public static String oneLine(String text) {
        return text.strip().replaceAll("\\s*(\\r\\n|\\r|\\n)\\s*", " / ");
    }

    /** Appends one UTF-8 line, creating parent folders first. */
    public static void append(Path file, String line) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
