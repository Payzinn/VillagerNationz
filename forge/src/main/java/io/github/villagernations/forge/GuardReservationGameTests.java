package io.github.villagernations.forge;

import com.mojang.authlib.GameProfile;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import io.github.villagernations.core.domain.GuardBook.Request;
import io.github.villagernations.forge.integration.guardvillagers.GuardAdapter;
import io.github.villagernations.forge.persistence.RegistryData;
import io.github.villagernations.forge.population.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.*;
import static io.github.villagernations.core.domain.GuardEvents.Result.*;

@GameTestHolder(VillagerNationsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GuardReservationGameTests {
    private static final String ROOM = "populationgametests.room";
    private GuardReservationGameTests() {}

    private static Request pair(WorldRuntime r, SettlementId home, List<NpcId> ids, int ticks) {
        return new Request(r.guards().orElseThrow().nextKey(), home, ids.subList(0, 2), false,
            Optional.empty(), r.tick() + ticks);
    }

    private static SettlementId register(WorldRuntime r, Mob mob) {
        var p = mob.blockPosition();
        var key = new ChunkKey("minecraft:overworld", p.getX() >> 4, p.getZ() >> 4);
        return r.observe(new VillageSite(key, "test:reserve_" + mob.getUUID(), p.getX(), p.getY(), p.getZ()))
            .orElseThrow().id();
    }

    /** Exercise the live mod session, including its real Forge join, leave, death and server tick listeners. */
    @GameTest(template = ROOM)
    public static void originalGuardGroup(GameTestHelper h) {
        var level = h.getLevel();
        var r = VillagerNationsMod.runtime(level.getServer()).orElseThrow();
        var service = r.guards().orElseThrow();
        var a = h.spawn(GuardAdapter.type(), 2, 2, 2);
        var b = h.spawn(GuardAdapter.type(), 4, 2, 2);
        var c = h.spawn(GuardAdapter.type(), 6, 2, 2);
        var home = register(r, a);
        var ids = List.of(a, b, c).stream().map(m -> r.populationStore().join(m.getUUID(), Optional.empty(),
            Optional.of(home), NpcView.Form.GUARD).orElseThrow().id()).toList();
        a.setCustomName(Component.literal("Sentinel"));
        a.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        h.runAfterDelay(5, () -> {
            var before = r.populationStore().census(home);
            var first = pair(r, home, ids, 200);
            var goals = a.targetSelector.getAvailableGoals().size();
            var health = a.getHealth();
            var mark = a.getPersistentData().getCompound("villagernations").copy();
            h.assertTrue(before.total() == 3 && before.guards() == 3 && ids.stream().allMatch(service::available),
                "Expected three confirmed originals");
            h.assertTrue(service.reserve(first) == RESERVED && service.start(first.key()) == STARTED,
                "Cannot start a group with two originals");
            var second = new Request(service.nextKey(), home, List.of(ids.get(2), ids.get(0)), false,
                Optional.empty(), r.tick() + 200);
            h.assertTrue(service.reserve(second) == BUSY && ids.stream().filter(service::available).count() == 1
                && service.available(ids.get(2)) && before.equals(r.populationStore().census(home)), "Partial second group");
            h.assertTrue(service.finish(first.key()) == COMPLETED && ids.stream().allMatch(service::available),
                "Completion leaked a reservation");
            h.assertTrue(a.getHealth() == health && a.getName().getString().equals("Sentinel")
                && a.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE)
                && a.targetSelector.getAvailableGoals().size() == goals
                && mark.equals(a.getPersistentData().getCompound("villagernations")), "Changed defender state");
            h.assertTrue(service.reserve(second) == RESERVED, "Refusal consumed a number");
            // Deliver the normal entity unload reason, then re-add the same object. No NBT clone.
            a.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(service.cancel(second.key()) == STALE && !service.available(ids.get(0))
                && service.available(ids.get(2)) && r.populationStore().census(home).guards() == 3
                && r.populationStore().find(ids.get(0)).orElseThrow().presence() == NpcView.Presence.UNLOADED,
                "Unload lost a guard or retained an assignment");
            a.revive();
            h.assertTrue(level.addFreshEntity(a), "Original could not return");
            h.runAfterDelay(4, () -> {
                h.assertTrue(ids.stream().allMatch(service::available) && level.getEntity(a.getUUID()) == a
                    && a.targetSelector.getAvailableGoals().stream()
                        .filter(g -> g.getGoal() instanceof DefendResidents).count() == 1
                    && a.targetSelector.getAvailableGoals().size() == goals
                    && r.populationStore().census(home).equals(before), "Repeated attachment changed identity or AI");
                var expiring = pair(r, home, ids, 2);
                h.assertTrue(service.reserve(expiring) == RESERVED, "Timeout fixture rejected");
                h.runAfterDelay(5, () -> {
                    h.assertTrue(ids.stream().allMatch(service::available)
                        && service.start(expiring.key()) == STALE, "Deadline did not release pair");
                    var fatal = pair(r, home, ids, 200);
                    h.assertTrue(service.reserve(fatal) == RESERVED && service.start(fatal.key()) == STARTED,
                        "Death fixture rejected");
                    b.kill();
                    h.runAfterDelay(25, () -> {
                        h.assertTrue(r.populationStore().find(ids.get(1)).orElseThrow().presence() == NpcView.Presence.DECEASED
                            && service.available(ids.get(0)), "Missing real death notification");
                        r.populationStore().leave(b.getUUID(), NpcView.Presence.DECEASED, r.tick());
                        h.assertTrue(b.isRemoved() && service.cancel(fatal.key()) == STALE
                            && r.populationStore().census(home).total() == 2 && r.populationStore().census(home).guards() == 2
                            && service.available(ids.get(0)) && service.available(ids.get(2))
                            && !service.available(ids.get(1)) && r.populationStore().members(home).size() == 2,
                            "Incorrect survivors after duplicate death");
                        a.discard();
                        c.discard();
                        h.succeed();
                    });
                });
            });
        });
    }

    @GameTest(template = ROOM)
    public static void conflictingTagAndTargetReturn(GameTestHelper h) {
        var level = h.getLevel();
        var data = new RegistryData();
        var a = h.spawn(GuardAdapter.type(), 2, 2, 2);
        var b = h.spawn(GuardAdapter.type(), 4, 2, 2);
        var extra = h.spawn(GuardAdapter.type(), 5, 2, 5);
        var guest = new FakePlayer(level, new GameProfile(new UUID(670, 9), "Fixture"));
        var player = new PlayerId(guest.getUUID());
        long[] time = {10};
        try (var r = new WorldRuntime(data, () -> time[0], UUID::randomUUID)) {
            var lookup = new GuardPresence(level.getServer(), r.worldId());
            var service = r.configureGuards(() -> true, () -> 20, new GuardEvents.Witness() {
                public boolean present(NpcView npc, String dimension) { return lookup.present(npc, dimension); }
                public boolean online(PlayerId target, String dimension) { return target.equals(player); }
            }, e -> {});
            var tracker = new Residents(r);
            tracker.observeGuards(lookup);
            var home = register(r, a);
            var ids = List.of(a, b).stream().map(m -> data.population().join(m.getUUID(), Optional.empty(),
                Optional.of(home), NpcView.Form.GUARD).orElseThrow().id()).toList();
            tracker.join(a, false, 200);
            tracker.join(b, false, 200);
            tracker.tick(level, 200, 40);
            var request = new Request(service.nextKey(), home, ids, false, Optional.of(player), 200);
            h.assertTrue(service.reserve(request) == RESERVED && service.start(request.key()) == STARTED, "Target setup");
            service.disconnected(player);
            service.disconnected(player);
            var retry = new Request(service.nextKey(), home, ids, false, Optional.of(player), 200);
            h.assertTrue(service.reserve(retry) == PAUSED && service.stats().available() == 2, "Reconnect bypassed pause");
            time[0] += 20;
            h.assertTrue(service.reserve(retry) == RESERVED, "Target did not return");
            extra.getPersistentData().put("villagernations", a.getPersistentData().getCompound("villagernations").copy());
            tracker.join(extra, true, 200);
            tracker.tick(level, 200, 40);
            h.assertTrue(service.stats().conflicts() == 1 && service.stats().assigned() == 0
                && service.stats().available() == 1 && data.population().entity(extra.getUUID()).isEmpty(),
                "Conflicting witness accepted");
            extra.discard();
            tracker.leave(extra);
            var plain = pair(r, home, ids, 100);
            h.assertTrue(service.stats().conflicts() == 0 && service.reserve(plain) == RESERVED
                && service.cancel(plain.key()) == CANCELLED && service.stats().available() == 2,
                "No reconciliation after unique proof");
        }
        a.discard();
        b.discard();
        h.succeed();
    }
}
