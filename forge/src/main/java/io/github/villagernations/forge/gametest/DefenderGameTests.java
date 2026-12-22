package io.github.villagernations.forge.gametest;

import static io.github.villagernations.forge.persistence.RegistryGameTests.legacy;

import com.mojang.authlib.GameProfile;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import io.github.villagernations.forge.VillagerNationsMod;
import io.github.villagernations.forge.integration.guardvillagers.GuardAdapter;
import io.github.villagernations.forge.persistence.RegistryData;
import io.github.villagernations.forge.population.*;
import io.github.villagernations.forge.reputation.ReputationEvents;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.gametest.*;

@GameTestHolder(VillagerNationsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DefenderGameTests {
    private static final String ROOM = "populationgametests.room";
    private DefenderGameTests() {}

    private static SettlementId village(RegistryData data, BlockPos center) {
        var key = new ChunkKey("minecraft:overworld", center.getX() >> 4, center.getZ() >> 4);
        var site = new VillageSite(key, "test:guards", center.getX(), center.getY(), center.getZ());
        return data.registry().orElseThrow().register(site, 0, SettlementDetails.Origin.ARTIFICIAL).orElseThrow().id();
    }

    private static FakePlayer player(GameTestHelper h, int index) {
        return new FakePlayer(h.getLevel(), new GameProfile(new UUID(705, index), "Defender" + index));
    }

    @GameTest(template = ROOM)
    public static void upstreamConversion(GameTestHelper h) {
        var level = h.getLevel();
        var api = VillagerNationsMod.api(level.getServer()).orElseThrow();
        var v = h.spawn(EntityType.VILLAGER, 2, 2, 2);
        v.setNoAi(true);
        var p = player(h, 1);
        p.setPose(Pose.CROUCHING);
        p.setShiftKeyDown(true);
        p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        h.runAfterDelay(5, () -> {
            var before = api.representation(v.getUUID()).orElseThrow();
            p.interactOn(v, InteractionHand.MAIN_HAND);
            var guards = level.getEntities(GuardAdapter.type(), v.getBoundingBox().inflate(0.2), Entity::isAlive);
            h.assertTrue(guards.size() == 1 && v.isRemoved(), "Upstream conversion not observed");
            var guard = guards.get(0);
            h.runAfterDelay(3, () -> {
                var after = api.representation(guard.getUUID()).orElseThrow();
                h.assertTrue(after.form() == NpcView.Form.GUARD && before.id().equals(after.id())
                    && before.settlement().equals(after.settlement()) && api.representation(v.getUUID()).isEmpty(),
                    "Guard identity lost in replacement");
                guard.discard();
                h.succeed();
            });
        });
    }

    @GameTest(template = ROOM)
    public static void defenderLifecycle(GameTestHelper h) {
        var level = h.getLevel();
        var data = new RegistryData();
        var guard = h.spawn(GuardAdapter.type(), 2, 2, 2);
        var golem = h.spawn(EntityType.IRON_GOLEM, 4, 2, 4);
        var built = EntityType.IRON_GOLEM.create(level);
        built.setPlayerCreated(true);
        var pos = guard.blockPosition();
        SettlementId id;
        NpcId logical;
        guard.setCustomName(Component.literal("Sentinel"));
        guard.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        guard.setHealth(8);
        var tag = new CompoundTag();
        try (var runtime = new WorldRuntime(data, level::getGameTime, UUID::randomUUID)) {
            var tracker = new Residents(runtime);
            id = village(data, pos);
            var old = legacy(data);
            old.putInt("schemaVersion", 6);
            old.remove("diplomacy");
            var migrated = RegistryData.decode(old);
            h.assertTrue(migrated.isDirty() && migrated.registry().orElseThrow().find(id).isPresent(),
                "Schema six upgrade failed");
            tracker.join(guard, false, 200);
            tracker.join(golem, false, 200);
            tracker.join(built, false, 200);
            tracker.tick(level, 200, 40);
            logical = data.population().entity(guard.getUUID()).orElseThrow().id();
            var census = data.population().census(id);
            h.assertTrue(census.total() == 1 && census.guards() == 1 && census.loadedGuards() == 1
                && census.golems() == 1 && data.population().entity(built.getUUID()).isEmpty(),
                "Invalid defender census");
            guard.saveWithoutId(tag);
            tracker.leave(guard);
            tracker.leave(golem);
            h.assertTrue(data.population().census(id).loadedGuards() == 0
                && data.population().census(id).guards() == 1, "Unload counted as death");
        }
        var copy = RegistryData.decode(data.save(new CompoundTag()));
        try (var runtime = new WorldRuntime(copy, level::getGameTime, UUID::randomUUID)) {
            var tracker = new Residents(runtime);
            var restored = GuardAdapter.type().create(level);
            restored.load(tag);
            restored.setPos(pos.getX() + 256, pos.getY(), pos.getZ());
            tracker.join(restored, true, 200);
            tracker.join(golem, true, 200);
            tracker.tick(level, 200, 40);
            var row = copy.population().entity(restored.getUUID()).orElseThrow();
            h.assertTrue(row.id().equals(logical) && row.settlement().orElseThrow().equals(id)
                && copy.population().entity(golem.getUUID()).orElseThrow().settlement().orElseThrow().equals(id)
                && copy.population().census(id).total() == 1 && restored.getHealth() == 8
                && restored.getName().getString().equals("Sentinel")
                && restored.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "Lost guard state");
        }
        guard.discard();
        golem.discard();
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void localDefence(GameTestHelper h) {
        var data = new RegistryData();
        var guard = h.spawn(GuardAdapter.type(), 2, 2, 2);
        var golem = h.spawn(EntityType.IRON_GOLEM, 4, 2, 4);
        var a = player(h, 2);
        var b = player(h, 3);
        a.setPos(guard.position());
        b.setPos(guard.position());
        var players = Map.of(a.getUUID(), a, b.getUUID(), b);
        long[] now = {1};
        try (var runtime = new WorldRuntime(data, () -> now[0], UUID::randomUUID)) {
            var home = village(data, guard.blockPosition());
            var events = new ReputationEvents(runtime, players::get);
            var tracker = new Residents(runtime);
            var pair = new Reputation.Pair(new PlayerId(a.getUUID()), home);
            tracker.join(guard, false, 200);
            tracker.join(golem, false, 200);
            tracker.tick(h.getLevel(), 200, 40);
            var source = a.damageSources().playerAttack(a);
            var hit = new LivingDamageEvent(guard, source, 1);
            events.hurt(hit);
            events.hurt(hit);
            for (var defender : List.of(guard, golem)) {
                events.hurt(new LivingDamageEvent(defender, source, 1000));
                var death = new LivingDeathEvent(defender, source);
                events.death(death);
                events.death(death);
            }
            h.assertTrue(data.population().census(home).total() == 1
                && runtime.queries().reputation(pair.player(), home).orElseThrow().reputation().points().intValueExact() == -45,
                "Duplicate penalty or missing attribution");
            var goals = new ArrayList<DefendResidents>();
            for (Mob mob : List.of(guard, golem)) {
                DefendResidents.attach(mob, runtime, home);
                var installed = mob.targetSelector.getAvailableGoals().stream().map(g -> g.getGoal())
                    .filter(DefendResidents.class::isInstance).map(DefendResidents.class::cast).toList();
                h.assertTrue(installed.size() == 1, "Repeated defender goal");
                var goal = installed.get(0);
                h.assertTrue(goal.eligible(a) && !goal.eligible(b), "Wrong player targeted");
                goals.add(goal);
            }
            h.getLevel().addNewPlayer(a);
            try {
                for (int tick = 0; tick < 120; tick++) {
                    now[0]++;
                    for (Mob mob : List.of(guard, golem)) {
                        mob.targetSelector.tick();
                        ((NeutralMob) mob).updatePersistentAnger(h.getLevel(), true);
                    }
                }
                h.assertTrue(guard.getTarget() == a && golem.getTarget() == a
                    && goals.stream().allMatch(DefendResidents::canContinueToUse), "Lost reputation target");
                // An external reset must release our anger UUID, then normal targeting can resume.
                a.setPos(guard.position().add(32, 0, 0));
                golem.setTarget(null);
                golem.targetSelector.tick();
                h.assertTrue(!golem.isAngryAt(a) && golem.getPersistentAngerTarget() == null,
                    "Reputation anger survived external target reset");
                a.setPos(guard.position());
                for (int tick = 0; tick < 25; tick++) {
                    now[0]++;
                    golem.targetSelector.tick();
                }
                h.assertTrue(golem.getTarget() == a, "Lost hostile target after reset");
                runtime.record(new Reputation.Action(UUID.randomUUID(), now[0], pair, Reputation.Cause.EMERALD_BLOCK)).orElseThrow();
                for (int tick = 0; tick < 15; tick++) {
                    guard.targetSelector.tick();
                    golem.targetSelector.tick();
                }
                h.assertTrue(goals.stream().noneMatch(g -> g.eligible(a)) && guard.getTarget() != a
                    && golem.getTarget() != a, "Hostility survived reconciliation");
                h.assertTrue(!golem.isAngryAt(a) && golem.getPersistentAngerTarget() == null,
                    "Reputation anger survived reconciliation");
            } finally {
                h.getLevel().removePlayerImmediately(a, Entity.RemovalReason.DISCARDED);
            }
        }
        guard.discard();
        golem.discard();
        h.succeed();
    }
}
