package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.core.domain.Territories;
import java.util.ArrayList;
import java.util.Arrays;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Coordinates inherit the settlement dimension. Acquisition order is preserved for deterministic ties. */
final class TerritoryTags {
    private TerritoryTags() {}

    static CompoundTag encode(Territories.Saved saved, ChunkKey center) {
        var tag = new CompoundTag();
        tag.putLong("due", saved.due());
        tag.putBoolean("initialized", saved.initialized());
        tag.putIntArray("sites", saved.sites());
        int[] chunks = new int[saved.land().size() * 2];
        int i = 0;
        for (var key : saved.land()) {
            chunks[i++] = key.chunkX();
            chunks[i++] = key.chunkZ();
        }
        tag.putIntArray("chunks", chunks);
        if (!saved.land().isEmpty() && !saved.land().get(0).equals(center)) tag.putBoolean("alternateStart", true);
        return tag;
    }

    static Territories.Saved decode(CompoundTag tag, ChunkKey center) {
        if (!tag.contains("due", Tag.TAG_LONG) || !tag.contains("initialized", Tag.TAG_BYTE)
                || (tag.getByte("initialized") & ~1) != 0 || !tag.contains("sites", Tag.TAG_INT_ARRAY)
                || !tag.contains("chunks", Tag.TAG_INT_ARRAY)) throw new IllegalArgumentException("Invalid territory");
        int[] chunks = tag.getIntArray("chunks");
        int[] sites = tag.getIntArray("sites");
        if (chunks.length % 2 != 0 || chunks.length > Territories.LIMIT * 2 || sites.length != 9) {
            throw new IllegalArgumentException("Invalid territory size");
        }
        var keys = new ArrayList<ChunkKey>();
        for (int i = 0; i < chunks.length; i += 2) keys.add(new ChunkKey(center.dimensionId(), chunks[i], chunks[i + 1]));
        // Unmarked schema 5 records must still begin at their geographic center.
        boolean alternate = !keys.isEmpty() && !keys.get(0).equals(center);
        if (alternate != tag.contains("alternateStart") || (alternate
                && (!tag.contains("alternateStart", Tag.TAG_BYTE) || tag.getByte("alternateStart") != 1))) {
            throw new IllegalArgumentException("Invalid territory start");
        }
        return new Territories.Saved(tag.getLong("due"), tag.getBoolean("initialized"),
            Arrays.stream(sites).boxed().toList(), keys);
    }
}
