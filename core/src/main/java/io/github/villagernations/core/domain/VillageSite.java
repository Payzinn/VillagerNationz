package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.ChunkKey;
import java.util.Objects;

/** Detached observation. The start and namespaced structure key identify the site, even if its center changes. */
public record VillageSite(ChunkKey start, String structure, int x, int y, int z) {
    public VillageSite {
        Objects.requireNonNull(start);
        Objects.requireNonNull(structure);
    }

    /** Pure eligibility check only. The caller must track uninterrupted qualifying days. */
    public static boolean eligible(int freeResidents, int beds, boolean bell, boolean overlaps, int consecutiveDays) {
        return suitable(freeResidents, beds, bell, overlaps) && consecutiveDays >= 3;
    }

    public static boolean suitable(int freeResidents, int beds, boolean bell, boolean overlaps) {
        return freeResidents >= 3 && beds >= 3 && bell && !overlaps;
    }
}
