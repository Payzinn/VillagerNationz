package io.github.villagernations.forge.population;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.GuardEvents;
import io.github.villagernations.forge.integration.guardvillagers.GuardAdapter;
import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.LivingEntity;

/** Session-scoped observations, not a second identity registry. No retained entities or chunk tickets. */
public final class GuardPresence implements GuardEvents.Witness {
    private final MinecraftServer server;
    private final UUID world;
    private final Map<UUID, Set<NpcId>> rejected = new HashMap<>();
    private final Map<NpcId, Integer> disputed = new HashMap<>();

    public GuardPresence(MinecraftServer server, UUID world) {
        this.server = server;
        this.world = world;
    }

    @Override public boolean online(PlayerId target, String dimension) {
        var player = server.getPlayerList().getPlayer(target.value());
        return player != null && player.isAlive() && player.level().dimension().location().toString().equals(dimension);
    }

    @Override public boolean present(NpcView row, String dimension) {
        if (disputed.containsKey(row.id())) return false;
        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(dimension)));
        if (level == null) return false;
        var entity = level.getEntity(row.entityId());
        if (!GuardAdapter.guard(entity) || !entity.isAlive() || entity.isRemoved()
                || LocalSites.loaded(level, entity.blockPosition()) == null) return false;
        var tag = entity.getPersistentData().getCompound(Residents.TAG);
        return tag.hasUUID("world") && world.equals(tag.getUUID("world"))
            && tag.hasUUID("npc") && row.id().value().equals(tag.getUUID("npc"))
            && tag.hasUUID("settlement") && row.settlement().orElseThrow().value().equals(tag.getUUID("settlement"));
    }

    /** Reject contradictory same-world evidence before the normal join path can rewrite the tag. */
    boolean admissible(WorldRuntime runtime, LivingEntity entity, Optional<NpcId> tag, Optional<NpcView> current) {
        var uuid = entity.getUUID();
        if (rejected.containsKey(uuid)) return false;
        var data = entity.getPersistentData().getCompound(Residents.TAG);
        var known = current.orElse(null);
        var claimed = tag.flatMap(runtime.populationStore()::find).orElse(null);
        if (!GuardAdapter.guard(entity) && !guard(known) && !guard(claimed)) return true;
        boolean mismatch = known != null && (guard(known) != GuardAdapter.guard(entity)
            || known.presence() == NpcView.Presence.DECEASED
            || tag.isPresent() && !tag.get().equals(known.id())
            || data.hasUUID("settlement") && !known.settlement().map(SettlementId::value)
                .filter(data.getUUID("settlement")::equals).isPresent());
        if (!mismatch && (tag.isEmpty() || known != null) && (data.isEmpty() || tag.isPresent())) return true;
        var ids = new HashSet<NpcId>();
        if (guard(known)) ids.add(known.id());
        if (guard(claimed)) ids.add(claimed.id());
        rejected.put(uuid, ids);
        for (var id : ids) {
            disputed.merge(id, 1, Integer::sum);
            runtime.guards().orElseThrow().conflict(id);
        }
        return false;
    }

    private static boolean guard(NpcView row) {
        return row != null && row.form() == NpcView.Form.GUARD;
    }

    void departed(WorldRuntime runtime, UUID entity) {
        var ids = rejected.remove(entity);
        if (ids == null) return;
        for (var id : ids) {
            if (disputed.merge(id, -1, Integer::sum) == 0) {
                disputed.remove(id);
                runtime.guards().orElseThrow().confirm(id);
            }
        }
    }
}
