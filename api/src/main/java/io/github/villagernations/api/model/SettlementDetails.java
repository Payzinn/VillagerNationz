package io.github.villagernations.api.model;

import java.util.Objects;

/** Persisted natural origin, block center, RGB and server game tick of first observation. */
public record SettlementDetails(ChunkKey start, String structure, int x, int y, int z,
                                int rgb, long foundedAtTick, long personalitySeed) {
    public SettlementDetails {
        Objects.requireNonNull(start);
        if (!structure.matches("[a-z0-9_.-]+:[a-z0-9/._-]+") || rgb < 0 || rgb > 0xffffff || foundedAtTick < 0) {
            throw new IllegalArgumentException("Invalid settlement details");
        }
    }

    public ChunkKey centerChunk() {
        return new ChunkKey(start.dimensionId(), x >> 4, z >> 4);
    }
}
