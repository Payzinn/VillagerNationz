package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.regex.Pattern;

/** Dimension resource ID and signed chunk coordinates, never block coordinates. */
public record ChunkKey(String dimensionId, int chunkX, int chunkZ) {
    private static final Pattern DIMENSION = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");

    public ChunkKey {
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (!DIMENSION.matcher(dimensionId).matches()) {
            throw new IllegalArgumentException("Expected namespace:path");
        }
    }
}
