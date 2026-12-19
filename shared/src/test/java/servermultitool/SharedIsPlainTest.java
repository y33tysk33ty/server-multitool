package servermultitool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The shared folder goes into every Minecraft version's jar, so it must not use any one version's classes. */
class SharedIsPlainTest {
    private static final Pattern TIED = Pattern.compile(
            "^import (static )?(net\\.minecraft(forge)?|net\\.neoforged|com\\.mojang|org\\.spongepowered|cpw)\\b.*");

    @Test
    void sharedCodeNamesNoMinecraftOrLoader() throws IOException {
        Path root = Path.of(System.getProperty("servermultitool.shared"));
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertFalse(files.isEmpty(), "no shared sources found");
        List<String> tied = new ArrayList<>();
        for (Path file : files) {
            for (String line : Files.readAllLines(file)) {
                if (TIED.matcher(line).matches()) {
                    tied.add(root.relativize(file) + ": " + line);
                }
            }
        }
        assertEquals(List.of(), tied);
    }
}
