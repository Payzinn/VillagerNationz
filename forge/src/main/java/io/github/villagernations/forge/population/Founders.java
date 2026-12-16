package io.github.villagernations.forge.population;

import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.api.model.NpcView;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.Founding;
import io.github.villagernations.core.domain.VillageSite;
import java.util.*;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;

/** Discover from unassigned residents, then continuously verify only a bounded set of loaded bells. */
final class Founders {
    private static final int CAPACITY = 16;
    private static final int RANGE = LocalSites.RADIUS;
    private record Trial(Founding proof, List<BlockPos> beds) {}
    private final Map<BlockPos, Trial> candidates = new TreeMap<>();
    private static final int WAIT_LIMIT = 64;
    private final NavigableSet<BlockPos> waiting = new TreeSet<>();
    private BlockPos cursor;
    private final WorldRuntime runtime;

    Founders(WorldRuntime runtime) {
        this.runtime = runtime;
    }

    private static boolean near(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) <= RANGE && Math.abs(a.getZ() - b.getZ()) <= RANGE
            && Math.abs(a.getY() - b.getY()) <= RANGE;
    }

    // One retry batch can contain many villagers in the same chunk. Read each block entity list once.
    void discover(ServerLevel level, BlockPos resident, Map<Long, List<BlockPos>> visited) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                int cx = (resident.getX() >> 4) + x;
                int cz = (resident.getZ() >> 4) + z;
                var bells = visited.computeIfAbsent(net.minecraft.world.level.ChunkPos.asLong(cx, cz), key -> {
                    var chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) return List.of();
                    return chunk.getBlockEntitiesPos().stream().filter(p -> chunk.getBlockState(p).is(Blocks.BELL))
                        .sorted().toList();
                });
                for (var pos : bells) {
                    if (near(resident, pos) && !candidates.containsKey(pos)) enqueue(pos);
                }
            }
        }
    }

    // Keep the next bounded window in circular position order, even when discovery always
    // starts in the same chunk. Waiting bells have no proof and earn no elapsed time.
    private void enqueue(BlockPos pos) {
        if (waiting.add(pos.immutable()) && waiting.size() > WAIT_LIMIT) {
            var tail = cursor == null ? null : waiting.floor(cursor);
            waiting.remove(tail == null ? waiting.last() : tail);
        }
    }

    private void admit(ServerLevel level) {
        while (candidates.size() < CAPACITY && !waiting.isEmpty()) {
            var next = cursor == null ? null : waiting.higher(cursor);
            cursor = next == null ? waiting.first() : next;
            waiting.remove(cursor);
            var chunk = LocalSites.loaded(level, cursor);
            if (chunk != null && chunk.getBlockState(cursor).is(Blocks.BELL)) {
                candidates.put(cursor, new Trial(new Founding(), new ArrayList<>()));
            }
        }
    }

    void prune(ServerLevel level) {
        waiting.removeIf(pos -> {
            var chunk = LocalSites.loaded(level, pos);
            return chunk == null || !chunk.getBlockState(pos).is(Blocks.BELL);
        });
    }

    int waiting() { return waiting.size(); }

    int active() { return candidates.size(); }

    private boolean available(ServerLevel level, BlockPos pos, Set<BlockPos> residents,
                              Set<BlockPos> claimed, Set<BlockPos> sleeping) {
        var chunk = LocalSites.loaded(level, pos);
        if (chunk == null || claimed.contains(pos)) return false;
        var state = chunk.getBlockState(pos);
        if (!(state.getBlock() instanceof BedBlock) || state.getValue(BedBlock.PART) != BedPart.HEAD
                || (state.getValue(BedBlock.OCCUPIED) && !sleeping.contains(pos))) return false;
        var foot = pos.relative(state.getValue(BedBlock.FACING).getOpposite());
        var other = LocalSites.loaded(level, foot);
        if (other == null) return false;
        var pair = other.getBlockState(foot);
        if (!pair.is(state.getBlock()) || pair.getValue(BedBlock.PART) != BedPart.FOOT
                || pair.getValue(BedBlock.FACING) != state.getValue(BedBlock.FACING)) return false;
        // Only consult the exact POI of an already loaded bed. A founder's own bed still counts.
        return residents.contains(pos) || level.getPoiManager().getFreeTickets(pos) > 0;
    }

    private boolean beds(ServerLevel level, BlockPos bell, List<BlockPos> verified, Set<BlockPos> residents,
                         Set<BlockPos> claimed, Set<BlockPos> sleeping) {
        verified.removeIf(pos -> !available(level, pos, residents, claimed, sleeping));
        if (verified.size() == 3) return true;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                var chunk = level.getChunkSource().getChunkNow((bell.getX() >> 4) + x, (bell.getZ() >> 4) + z);
                if (chunk == null) return false;
                for (var pos : chunk.getBlockEntitiesPos()) {
                    if (near(pos, bell) && !verified.contains(pos) && available(level, pos, residents, claimed, sleeping)) {
                        verified.add(pos.immutable());
                        if (verified.size() == 3) return true;
                    }
                }
            }
        }
        return false;
    }

    private record Observation(boolean free, Optional<BlockPos> home, Optional<BlockPos> sleeping) {}

    private Observation observe(Villager v) {
        return new Observation(v.isAlive() && Founding.free(runtime.populationStore().entity(v.getUUID())),
            v.getBrain().getMemory(MemoryModuleType.HOME).filter(h -> h.dimension() == v.level().dimension())
                .map(net.minecraft.core.GlobalPos::pos), v.getSleepingPos());
    }

    void tick(ServerLevel level, long grace, BiConsumer<Villager, NpcView> mark) {
        admit(level);
        if (candidates.isEmpty()) return;
        // Never retain an entity or a HOME observation across ticks.
        var observations = new IdentityHashMap<Villager, Observation>();
        candidates.entrySet().removeIf(entry -> {
            var bell = entry.getKey();
            var chunk = LocalSites.loaded(level, bell);
            if (chunk == null || !chunk.getBlockState(bell).is(Blocks.BELL)) return true;
            var villagers = level.getEntitiesOfClass(Villager.class, new AABB(bell).inflate(RANGE));
            var available = new ArrayList<Villager>();
            var residents = new HashSet<BlockPos>();
            var sleeping = new HashSet<BlockPos>();
            var claimed = new HashSet<BlockPos>();
            var population = runtime.populationStore();
            for (var villager : villagers) {
                var state = observations.computeIfAbsent(villager, this::observe);
                if (state.free() && near(bell, villager.blockPosition())) {
                    available.add(villager);
                    state.sleeping().ifPresent(sleeping::add);
                    state.home().ifPresent(residents::add);
                } else {
                    state.home().ifPresent(claimed::add);
                }
            }
            if (available.size() < 3 || LocalSites.overlap(runtime, level, bell, grace)) return true;
            var trial = entry.getValue();
            if (!beds(level, bell, trial.beds(), residents, claimed, sleeping)) return true;
            if (!trial.proof().observe(runtime.tick(), available.size(), trial.beds().size(), true, false)) return false;
            var key = new ChunkKey(level.dimension().location().toString(), bell.getX() >> 4, bell.getZ() >> 4);
            var site = new VillageSite(key, "villagernations:bell/" + bell.getX() + "/" + bell.getY() + "/" + bell.getZ() + "/" + runtime.tick(),
                bell.getX(), bell.getY(), bell.getZ());
            var result = runtime.found(trial.proof(), site, available.stream().map(Villager::getUUID).toList(),
                trial.beds().size(), true, false);
            if (result.isPresent()) {
                observations.clear();
                for (var villager : available) mark.accept(villager, population.entity(villager.getUUID()).orElseThrow());
            }
            return result.isPresent();
        });
    }
}
