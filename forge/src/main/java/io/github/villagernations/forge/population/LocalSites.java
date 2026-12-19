package io.github.villagernations.forge.population;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

/** Loaded structural evidence, never nearest-center ownership. */
public final class LocalSites {
    static final int RADIUS = 16;
    private static final int CLEARANCE = RADIUS * 2;

    private LocalSites() {}

    static LevelChunk loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static boolean active(WorldRuntime runtime, SettlementId id, long now, long grace) {
        return runtime.populationStore().census(id).status(now, grace) != PopulationView.Status.DESTROYED;
    }

    /** Unresolved references also veto founding. A reference may outlive the loaded start. */
    static boolean evidence(WorldRuntime runtime, ServerLevel level, LevelChunk chunk, long grace,
                            Set<SettlementId> matches) {
        var registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        String dimension = level.dimension().location().toString();
        boolean unresolved = false;
        for (var entry : chunk.getAllReferences().entrySet()) {
            var key = registry.getResourceKey(entry.getKey());
            if (key.isEmpty() || !registry.getHolderOrThrow(key.get()).is(StructureTags.VILLAGE)) continue;
            for (long packed : entry.getValue()) {
                var start = new ChunkPos(packed);
                var id = runtime.origin(new ChunkKey(dimension, start.x, start.z), key.get().location().toString());
                if (id.isEmpty()) unresolved = true;
                else if (active(runtime, id.get(), level.getGameTime(), grace)) matches.add(id.get());
            }
        }
        return unresolved;
    }

    /** Structural fallback for a raid whose POI center has neither a settlement center nor a claim. */
    public static Optional<SettlementId> raidVillage(WorldRuntime runtime, ServerLevel level, BlockPos pos, long grace) {
        if (level.dimension() != Level.OVERWORLD) return Optional.empty();
        var chunk = loaded(level, pos);
        if (chunk == null) return Optional.empty();
        var matches = new HashSet<SettlementId>();
        if (evidence(runtime, level, chunk, grace, matches) || matches.size() != 1) return Optional.empty();
        return matches.stream().findFirst();
    }

    static Optional<SettlementId> owner(WorldRuntime runtime, ServerLevel level, BlockPos pos, long grace) {
        if (level.dimension() != Level.OVERWORLD) return Optional.empty();
        var chunk = loaded(level, pos);
        if (chunk == null) return Optional.empty();
        var matches = new HashSet<SettlementId>();
        if (evidence(runtime, level, chunk, grace, matches)) return Optional.empty();
        nearby(runtime, level, pos, grace, RADIUS, true, matches);
        return matches.size() == 1 ? matches.stream().findFirst() : Optional.empty();
    }

    static boolean overlap(WorldRuntime runtime, ServerLevel level, BlockPos bell, long grace) {
        var matches = new HashSet<SettlementId>();
        nearby(runtime, level, bell, grace, CLEARANCE, false, matches);
        if (!matches.isEmpty()) return true;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                var chunk = level.getChunkSource().getChunkNow((bell.getX() >> 4) + x, (bell.getZ() >> 4) + z);
                if (chunk == null || evidence(runtime, level, chunk, grace, matches) || !matches.isEmpty()) return true;
            }
        }
        return false;
    }

    private static void nearby(WorldRuntime runtime, ServerLevel level, BlockPos pos, long grace, int radius,
                               boolean artificialOnly, Set<SettlementId> matches) {
        String dimension = level.dimension().location().toString();
        for (int x = (pos.getX() - radius) >> 4; x <= (pos.getX() + radius) >> 4; x++) {
            for (int z = (pos.getZ() - radius) >> 4; z <= (pos.getZ() + radius) >> 4; z++) {
                for (var row : runtime.queries().centeredIn(new ChunkKey(dimension, x, z))) {
                    var d = row.details().orElseThrow();
                    if (artificialOnly && d.origin() != SettlementDetails.Origin.ARTIFICIAL) continue;
                    if (Math.abs(d.x() - pos.getX()) <= radius && Math.abs(d.z() - pos.getZ()) <= radius
                            && active(runtime, row.id(), level.getGameTime(), grace)) matches.add(row.id());
                }
            }
        }
    }
}
