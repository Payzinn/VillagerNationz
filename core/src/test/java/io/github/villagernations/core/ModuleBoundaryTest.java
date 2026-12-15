package io.github.villagernations.core;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModuleBoundaryTest {
    private static final Pattern PLATFORM = Pattern.compile(
        "\\b(?:net\\.(?:minecraft|minecraftforge|fabricmc)|guardvillagers|io\\.github\\.villagernations\\.forge)\\.");

    @ParameterizedTest
    @ValueSource(strings = {"api", "core"})
    void productionSourcesArePlatformIndependent(String module) throws IOException {
        Path root = Path.of("..", module, "src/main/java");
        try (var files = Files.walk(root)) {
            var sources = files.filter(Files::isRegularFile)
                .filter(path -> path.toString().endsWith(".java"))
                .filter(path -> !path.endsWith("package-info.java") && !path.endsWith("module-info.java"))
                .toList();
            assertFalse(sources.isEmpty(), () -> "No production sources in " + root);
            for (Path source : sources) {
                String code = Files.readString(source).replaceAll("\\s*\\.\\s*", ".");
                assertFalse(PLATFORM.matcher(code).find(), () -> "Platform reference in " + source);
            }
        }
    }
}
