package io.github.villagernations.core;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ModuleBoundaryTest {
    private static final String[] FORBIDDEN_IMPORTS = {
        "net.minecraft",
        "net.minecraftforge",
        "net.fabricmc",
        "guardvillagers"
    };

    @Test
    void apiAndCoreSourcesDoNotImportPlatformOrIntegrationTypes() throws IOException {
        Path root = Path.of("..").toAbsolutePath().normalize();
        Path apiSources = root.resolve("api/src/main/java");
        Path coreSources = root.resolve("core/src/main/java");
        try (Stream<Path> sources = Stream.concat(
            javaSources(apiSources),
            javaSources(coreSources))) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                String contents = Files.readString(source);
                for (String forbiddenImport : FORBIDDEN_IMPORTS) {
                    assertFalse(contents.contains("import " + forbiddenImport),
                        () -> source + " must not import " + forbiddenImport);
                }
            }
        }
    }

    private static Stream<Path> javaSources(Path root) throws IOException {
        return Files.isDirectory(root) ? Files.walk(root) : Stream.empty();
    }
}
