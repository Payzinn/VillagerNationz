package io.github.villagernations.forge.population;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.Population;
import java.util.*;
import io.github.villagernations.forge.integration.guardvillagers.GuardAdapter;
import io.github.villagernations.forge.network.BeltSync;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;

/** One instance per server thread. Queue entries are removed on leave, including cancelled conversions. */
public final class Residents {
    static final String TAG = "villagernations";
    private static final int BATCH = 64;
    private record Arrival(LivingEntity entity, Optional<SettlementId> inherited) {}
    private final Map<UUID, Arrival> pending = new LinkedHashMap<>();
    private final Map<UUID, LivingEntity> free = new LinkedHashMap<>();
    private final WorldRuntime runtime;
    private final Founders founders;
    private final BeltSync belts = new BeltSync();
    public BeltSync belts() { return belts; }

    private GuardPresence presence;

    public void observeGuards(GuardPresence presence) {
        this.presence = Objects.requireNonNull(presence);
    }

    private final GuardAdapter guards = new GuardAdapter();

    public GuardAdapter guards() { return guards; }

    public static boolean supported(Entity entity) {
        return entity instanceof Villager || entity instanceof ZombieVillager || GuardAdapter.guard(entity)
            || entity instanceof IronGolem golem && !golem.isPlayerCreated();
    }

    public Residents(WorldRuntime runtime) {
        this.runtime = runtime;
        founders = new Founders(runtime);
    }

    public void join(LivingEntity entity, boolean fromDisk, long grace) {
        if (!supported(entity)) return;
        if (!fromDisk) guards.arrival(entity);
        // Forge adds the replacement before LivingConversionEvent.Post. Resolve at tick end.
        var inherited = !fromDisk && entity instanceof Villager baby && baby.getAge() == -24000
            ? parents(baby, grace) : Optional.<SettlementId>empty();
        // A replay must not retain the same resident in both work lists.
        free.remove(entity.getUUID());
        pending.putIfAbsent(entity.getUUID(), new Arrival(entity, inherited));
    }

    /** Vanilla 1.20.1 does not fire BabyEntitySpawnEvent for villagers. At join both parents
     * have just entered cooldown and the child is at the initiating parent's exact position. */
    private Optional<SettlementId> parents(Villager child, long grace) {
        var level = (ServerLevel) child.level();
        var parents = level.getEntitiesOfClass(Villager.class, child.getBoundingBox(),
            v -> v.getAge() == 6000 && v.position().equals(child.position()));
        // The two parents can occupy the same position. Require one distinct linked pair,
        // accepting reciprocal BREED_TARGET memories without choosing an arbitrary adult.
        Villager first = null;
        Villager second = null;
        for (var adult : parents) {
            var partner = adult.getBrain().getMemory(MemoryModuleType.BREED_TARGET).orElse(null);
            if (!(partner instanceof Villager mate) || mate == adult || mate.getAge() != 6000
                    || mate.level() != level || !mate.isAlive()) continue;
            if (first != null && !(adult == second && mate == first)) return Optional.empty();
            first = adult;
            second = mate;
        }
        if (first == null) return Optional.empty();
        var pop = runtime.populationStore();
        return Population.inherit(child.getUUID(), pop.entity(first.getUUID()).flatMap(NpcView::settlement),
            pop.entity(second.getUUID()).flatMap(NpcView::settlement),
            LocalSites.owner(runtime, level, child.blockPosition(), grace));
    }

    public void leave(LivingEntity entity) {
        if (GuardAdapter.guard(entity)) guards.finish(entity, this::convert);
        var id = entity.getUUID();
        belts.leave(id);
        pending.remove(id);
        free.remove(id);
        var reason = entity.getRemovalReason();
        var status = reason == Entity.RemovalReason.KILLED ? NpcView.Presence.DECEASED
            : reason == Entity.RemovalReason.DISCARDED ? NpcView.Presence.UNKNOWN : NpcView.Presence.UNLOADED;
        runtime.populationStore().leave(id, status, entity.level().getGameTime());
        if (presence != null) presence.departed(runtime, id);
    }

    public void convert(LivingEntity before, LivingEntity after) {
        if (!(before instanceof Villager && GuardAdapter.guard(after))
                && !((before instanceof Villager || GuardAdapter.guard(before)) && after instanceof ZombieVillager)
                && !(before instanceof ZombieVillager && after instanceof Villager)) return;
        var form = form(after);
        runtime.populationStore().convert(before.getUUID(), after.getUUID(), form).ifPresent(row -> {
            free.remove(before.getUUID());
            pending.remove(before.getUUID());
            mark(after, row);
        });
    }

    private static NpcView.Form form(LivingEntity entity) {
        if (GuardAdapter.guard(entity)) return NpcView.Form.GUARD;
        if (entity instanceof IronGolem) return NpcView.Form.IRON_GOLEM;
        if (entity instanceof ZombieVillager) return NpcView.Form.ZOMBIE_VILLAGER;
        return NpcView.Form.VILLAGER;
    }

    private Optional<NpcId> tag(LivingEntity entity) {
        var tag = entity.getPersistentData().getCompound(TAG);
        return tag.hasUUID("world") && tag.getUUID("world").equals(runtime.worldId()) && tag.hasUUID("npc")
            ? Optional.of(new NpcId(tag.getUUID("npc"))) : Optional.empty();
    }

    private void mark(LivingEntity entity, NpcView row) {
        var data = new CompoundTag();
        data.putUUID("world", runtime.worldId());
        data.putUUID("npc", row.id().value());
        row.settlement().ifPresent(s -> data.putUUID("settlement", s.value()));
        if (row.settlement().isPresent()) {
            if (GuardAdapter.guard(entity) || entity instanceof IronGolem) {
                DefendResidents.attach((Mob) entity, runtime, row.settlement().get());
            }
            if (entity instanceof Villager || GuardAdapter.guard(entity)) belts.assign(entity, runtime, row);
        }
        if (!data.equals(entity.getPersistentData().get(TAG))) entity.getPersistentData().put(TAG, data);
        if (presence != null && GuardAdapter.guard(entity) && row.settlement().isPresent())
            runtime.guards().orElseThrow().confirm(row.id());
    }

    private void attach(Arrival arrival, long grace) {
        var entity = arrival.entity();
        if (entity.isRemoved() || !(entity.level() instanceof ServerLevel level)) return;
        var pop = runtime.populationStore();
        var existing = pop.entity(entity.getUUID());
        if (presence != null && !presence.admissible(runtime, entity, tag(entity), existing)) return;
        if (entity instanceof ZombieVillager && existing.isEmpty()) return;
        var owner = existing.flatMap(NpcView::settlement).or(arrival::inherited);
        if (owner.isEmpty() && !(entity instanceof ZombieVillager)) {
            owner = LocalSites.owner(runtime, level, entity.blockPosition(), grace);
        }
        pop.join(entity.getUUID(), tag(entity), owner, form(entity)).ifPresent(row -> {
            mark(entity, row);
            if (row.settlement().isEmpty() && !(entity instanceof ZombieVillager) && level.dimension() == net.minecraft.world.level.Level.OVERWORLD) {
                free.put(entity.getUUID(), entity);
            }
        });
    }

    private static <T> T first(Map<UUID, T> queue) {
        var it = queue.values().iterator();
        var value = it.next();
        it.remove();
        return value;
    }

    public int waitingCandidates() { return founders.waiting(); }

    public int queuedResidents() { return pending.size() + free.size(); }

    public int activeCandidates() { return founders.active(); }

    public void tick(ServerLevel level, long grace, int retryTicks) {
        guards.clear();
        for (int count = Math.min(BATCH, pending.size()); count > 0; count--) attach(first(pending), grace);
        if (runtime.tick() % retryTicks == 0) {
            founders.prune(level);
            var visited = new HashMap<Long, List<BlockPos>>();
            for (int count = Math.min(BATCH, free.size()); count > 0; count--) {
                var villager = first(free);
                if (villager.isRemoved()) continue;
                var owner = LocalSites.owner(runtime, level, villager.blockPosition(), grace);
                if (owner.isPresent()) attach(new Arrival(villager, owner), grace);
                else free.put(villager.getUUID(), villager);
                if (villager instanceof Villager && free.containsKey(villager.getUUID())) founders.discover(level, villager.blockPosition(), visited);
            }
        }
        founders.tick(level, grace, (villager, row) -> {
            free.remove(villager.getUUID());
            mark(villager, row);
        });
    }
}
