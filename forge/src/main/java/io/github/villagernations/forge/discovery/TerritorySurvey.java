package io.github.villagernations.forge.discovery;

import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.Territories;
import io.github.villagernations.forge.config.ModSettings;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.PoiTypeTags;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Palette-filtered reads on the server thread. Never ask the POI manager to load a region. */
public final class TerritorySurvey {
    private static final long BUDGET_NS = 2_000_000;

    private TerritorySurvey() {}

    public static void tick(ServerLevel level, WorldRuntime runtime, ModSettings settings) {
        long start = System.nanoTime();
        runtime.updateTerritories(settings.graceTicks(), settings.territoryTicks(), settings.expansion(),
            key -> read(level, key), () -> System.nanoTime() - start < BUDGET_NS);
    }

    private static boolean site(BlockState state) {
        return state.is(Blocks.BELL) || PoiTypes.forState(state)
            .map(type -> type.is(PoiTypes.HOME) || type.is(PoiTypeTags.ACQUIRABLE_JOB_SITE)).orElse(false);
    }

    public static Optional<Territories.Evidence> read(ServerLevel level, ChunkKey key) {
        if (!key.dimensionId().equals(level.dimension().location().toString())) return Optional.empty();
        var chunk = level.getChunkSource().getChunkNow(key.chunkX(), key.chunkZ());
        if (chunk == null) return Optional.empty();
        int[] counts = new int[2];
        chunk.findBlocks(TerritorySurvey::site, (pos, state) -> {
            if (PoiTypes.forState(state).filter(type -> type.is(PoiTypes.HOME)).isPresent()) counts[0]++;
            else counts[1]++;
        });
        return Optional.of(new Territories.Evidence(Math.min(Territories.LIMIT, counts[0]), counts[1] > 0));
    }
}
