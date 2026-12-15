package io.github.villagernations.forge.discovery;

import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.core.domain.VillageSite;
import io.github.villagernations.forge.bootstrap.ServerSessions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.event.level.ChunkEvent;

/** Reads only start metadata from the supplied chunk. References alone never establish an identity. */
public final class VillageDiscovery {
    private final ServerSessions sessions;

    public VillageDiscovery(ServerSessions sessions) {
        this.sessions = sessions;
    }

    public void loaded(ChunkEvent.Load event) {
        if (event.getChunk() instanceof LevelChunk chunk && chunk.getLevel() instanceof ServerLevel level
                && level.dimension().equals(Level.OVERWORLD) && !chunk.getAllStarts().isEmpty()) {
            sessions.find(level.getServer()).ifPresent(runtime -> sites(chunk).forEach(runtime::observe));
        }
    }

    public static List<VillageSite> sites(LevelChunk chunk) {
        var level = chunk.getLevel();
        if (!level.dimension().equals(Level.OVERWORLD)) return List.of();
        var structures = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var pos = chunk.getPos();
        var result = new ArrayList<VillageSite>();
        for (var start : chunk.getAllStarts().values()) {
            if (!start.isValid() || !pos.equals(start.getChunkPos())) continue;
            var key = structures.getResourceKey(start.getStructure());
            if (key.isEmpty() || !structures.getHolderOrThrow(key.get()).is(StructureTags.VILLAGE)) continue;
            var center = start.getBoundingBox().getCenter();
            var origin = new ChunkKey(level.dimension().location().toString(), pos.x, pos.z);
            result.add(new VillageSite(origin, key.get().location().toString(),
                center.getX(), center.getY(), center.getZ()));
        }
        result.sort(Comparator.comparing(VillageSite::structure));
        return List.copyOf(result);
    }
}
