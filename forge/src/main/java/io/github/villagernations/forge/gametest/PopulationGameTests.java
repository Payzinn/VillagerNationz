package io.github.villagernations.forge.gametest;

import static io.github.villagernations.forge.persistence.RegistryGameTests.legacy;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.Territories;
import io.github.villagernations.core.domain.VillageSite;
import io.github.villagernations.forge.VillagerNationsMod;
import io.github.villagernations.forge.discovery.TerritorySurvey;
import io.github.villagernations.forge.persistence.RegistryData;
import io.github.villagernations.forge.population.Residents;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.core.Direction;
import io.github.villagernations.core.domain.Founding;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.gametest.GameTestHolder;
import org.slf4j.LoggerFactory;

@GameTestHolder(VillagerNationsMod.MOD_ID)
public final class PopulationGameTests {
    private PopulationGameTests() {}

    @GameTest(template = "room")
    public static void physicalLifecycle(GameTestHelper helper) {
        var level = helper.getLevel();
        var api = VillagerNationsMod.api(level.getServer()).orElseThrow();
        var first = helper.spawn(EntityType.VILLAGER, 2, 2, 2);
        var second = helper.spawn(EntityType.VILLAGER, 5, 2, 2);
        for (var v : List.of(first, second)) {
            v.setNoAi(true);
            v.setNoGravity(true);
        }
        helper.runAfterDelay(3, () -> {
            var id = api.representation(first.getUUID()).orElseThrow().id();
            var zombie = first.convertTo(EntityType.ZOMBIE_VILLAGER, false);
            ForgeEventFactory.onLivingConvert(first, zombie);
            helper.assertTrue(api.representation(zombie.getUUID()).orElseThrow().id().equals(id), "Lost identity");
            var cured = zombie.convertTo(EntityType.VILLAGER, false);
            ForgeEventFactory.onLivingConvert(zombie, cured);
            helper.assertTrue(api.representation(cured.getUUID()).orElseThrow().id().equals(id), "Cure duplicated NPC");
            helper.assertTrue(api.representation(first.getUUID()).isEmpty(), "Old UUID retained");
            cured.kill();
            helper.runAfterDelay(25, () -> {
                helper.assertTrue(api.npc(id).orElseThrow().presence() == NpcView.Presence.DECEASED, "Death missed");
                second.discard();
                helper.succeed();
            });
        });
    }

    private static SettlementId create(RegistryData data, BlockPos center, String name) {
        var key = new ChunkKey("minecraft:overworld", center.getX() >> 4, center.getZ() >> 4);
        var site = new VillageSite(key, "test:" + name, center.getX(), center.getY(), center.getZ());
        return data.registry().orElseThrow().register(site, 0, SettlementDetails.Origin.ARTIFICIAL).orElseThrow().id();
    }

    @GameTest(template = "room")
    public static void disputedBorderAndBirth(GameTestHelper helper) {
        var level = helper.getLevel();
        var data = new RegistryData();
        try (var runtime = new WorldRuntime(data, level::getGameTime, UUID::randomUUID)) {
            var residents = new Residents(runtime);
            var center = helper.absolutePos(new BlockPos(4, 2, 4));
            var a = create(data, center.west(16), "west");
            var b = create(data, center.east(16), "east");
            var left = helper.spawn(EntityType.VILLAGER, 1, 2, 4);
            var right = helper.spawn(EntityType.VILLAGER, 7, 2, 4);
            var border = helper.spawn(EntityType.VILLAGER, 4, 2, 4);
            for (var v : List.of(left, right, border)) residents.join(v, false, 1);
            residents.tick(level, 1, 1);
            var pop = data.population();
            helper.assertTrue(pop.census(a).total() == 1 && pop.census(b).total() == 1, "Neighbor attribution");
            helper.assertTrue(pop.entity(border.getUUID()).orElseThrow().settlement().isEmpty(), "Ambiguous owner");
            var baby = left.getBreedOffspring(level, right);
            left.setAge(6000);
            right.setAge(6000);
            left.getBrain().setMemory(MemoryModuleType.BREED_TARGET, right);
            baby.setAge(-24000);
            baby.moveTo(left.getX(), left.getY(), left.getZ(), 0, 0);
            level.addFreshEntityWithPassengers(baby);
            residents.join(baby, false, 1);
            residents.join(baby, false, 1);
            residents.tick(level, 1, 1);
            helper.assertTrue(pop.census(a).total() == 2, "Local parent not selected");
            // The parents are at a disputed border. Neither local fallback nor an entity tag can pick an owner.
            left.moveTo(border.position());
            right.moveTo(border.position());
            var inherited = left.getBreedOffspring(level, right);
            inherited.setAge(-24000);
            inherited.moveTo(left.getX(), left.getY(), left.getZ(), 0, 0);
            level.addFreshEntityWithPassengers(inherited);
            residents.join(inherited, false, 1);
            residents.tick(level, 1, 1);
            helper.assertTrue(pop.entity(inherited.getUUID()).orElseThrow().settlement().isPresent(),
                "Mixed parents lost at disputed border");
            left.moveTo(center.east(3).getCenter());
            left.getPersistentData().getCompound("villagernations").putUUID("settlement", b.value());
            residents.leave(left);
            residents.join(left, true, 1);
            residents.tick(level, 1, 1);
            helper.assertTrue(pop.entity(left.getUUID()).orElseThrow().settlement().orElseThrow().equals(a),
                "Relocation changed origin");
            helper.assertTrue(left.getPersistentData().getCompound("villagernations").getUUID("settlement").equals(a.value()),
                "Stale NBT won over registry");
            for (var v : List.of(left, right, border, baby, inherited)) v.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "room")
    public static void playerIsolation(GameTestHelper helper) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var server = helper.getLevel().getServer();
        var api = VillagerNationsMod.api(server).orElseThrow();
        var admin = helper.makeMockPlayer();
        var visitor = helper.makeMockPlayer();
        var source = server.createCommandSourceStack().withSuppressedOutput();
        var dispatcher = server.getCommands().getDispatcher();
        helper.assertTrue(dispatcher.execute("vn settlement list", source.withEntity(admin).withPermission(4)) == 1,
            "Operator query denied");
        try {
            dispatcher.execute("vn settlement list", source.withEntity(visitor).withPermission(0));
            helper.fail("Operator access leaked");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException denied) {
            helper.assertTrue(denied.getCursor() == 0, "Visitor could see commands");
        }
        helper.assertTrue(api.representation(admin.getUUID()).isEmpty()
            && api.representation(visitor.getUUID()).isEmpty(), "Player registered as NPC");
        helper.succeed();
    }

    @GameTest(template = "room")
    public static void migrationAndPopulation(GameTestHelper helper) {
        var source = new RegistryData();
        var entity = new UUID(42, 3);
        try (var runtime = new WorldRuntime(source, () -> 1, UUID::randomUUID)) {
            var site = new VillageSite(new ChunkKey("test:world", 1, 2), "minecraft:village_plains", 0, 64, 0);
            var owner = runtime.observe(site).orElseThrow().id();
            var old = legacy(source);
            old.putInt("schemaVersion", 2);
            old.remove("diplomacy");
            old.remove("population");
            old.getList("settlements", Tag.TAG_COMPOUND).getCompound(0).getCompound("details").remove("origin");
            var migrated = RegistryData.decode(old);
            helper.assertTrue(migrated.isDirty() && migrated.load().equals(source.load()), "Lost v2 settlement");
            var row = migrated.population().join(entity, Optional.empty(), Optional.of(owner)).orElseThrow();
            var saved = migrated.save(new CompoundTag());
            var reload = RegistryData.decode(saved);
            helper.assertTrue(reload.population().census(owner).unloaded() == 1, "Restart retained loaded state");
            helper.assertTrue(reload.population().join(entity, Optional.empty(), Optional.empty()).orElseThrow()
                .equals(row) && !reload.isDirty(), "Failed reconciliation");
            reload.population().leave(entity, NpcView.Presence.DECEASED, 10);
            var dead = RegistryData.decode(reload.save(new CompoundTag()));
            var partial = dead.population().census(owner);
            helper.assertTrue(partial.emptySince().isEmpty() && !partial.trackedFromFounding()
                && partial.status(99999, 0) == PopulationView.Status.INCOMPLETE, "Partial site released");
            var v3 = legacy(dead);
            v3.putInt("schemaVersion", 3);
            v3.remove("diplomacy");
            v3.getList("settlements", Tag.TAG_COMPOUND).getCompound(0).putLong("emptySince", 10);
            var upgraded = RegistryData.decode(v3);
            helper.assertTrue(upgraded.isDirty() && upgraded.population().census(owner).emptySince().isEmpty(),
                "Legacy timer trusted without coverage");
            var late = new UUID(42, 4);
            var arrival = upgraded.population().join(late, Optional.empty(), Optional.of(owner)).orElseThrow();
            var reopened = RegistryData.decode(upgraded.save(new CompoundTag()));
            helper.assertTrue(reopened.population().census(owner).unloaded() == 1
                && reopened.population().entity(late).orElseThrow().settlement().equals(arrival.settlement()),
                "Late population lost after restart");
            saved = legacy(migrated);
            var rows = saved.getList("population", Tag.TAG_COMPOUND);
            rows.add(rows.getCompound(0).copy());
            try {
                RegistryData.decode(saved);
                helper.fail("Duplicate physical ID accepted");
            } catch (IllegalArgumentException expected) {
                helper.assertTrue(rows.size() == 2, "Input changed");
            }
        }
        helper.succeed();
    }

    private static BlockPos buildVillage(GameTestHelper helper) {
        var level = helper.getLevel();
        var bell = helper.absolutePos(new BlockPos(20, 2, 20));
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) level.setBlock(bell.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        }
        level.setBlock(bell, Blocks.BELL.defaultBlockState(), 2);
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        for (int x = -1; x <= 1; x++) {
            level.setBlock(bell.offset(x, 0, 1), bed.setValue(BedBlock.PART, BedPart.FOOT), 2);
            level.setBlock(bell.offset(x, 0, 2), bed.setValue(BedBlock.PART, BedPart.HEAD), 2);
        }
        return bell;
    }

    @GameTest(template = "district", batch = "founding")
    public static void occupiedBedsAndFormation(GameTestHelper helper) {
        var level = helper.getLevel();
        // A previous batch can leave AI just outside the structure. A foreign HOME
        // in the survey box vetoes even an empty bed claimed by a founder.
        var bell = buildVillage(helper);
        var survey = new net.minecraft.world.phys.AABB(bell).inflate(16, 2, 16);
        helper.runAfterDelay(3, () -> {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    helper.assertTrue(level.getChunkSource().getChunkNow((bell.getX() >> 4) + x,
                        (bell.getZ() >> 4) + z) != null, "Incomplete founding survey");
                }
            }
            // Clear only the interior of this dedicated test structure, before spawning the roster.
            level.getEntitiesOfClass(net.minecraft.world.entity.npc.Villager.class, survey)
                .forEach(v -> v.discard());
            var people = List.of(helper.spawn(EntityType.VILLAGER, 18, 2, 18),
                helper.spawn(EntityType.VILLAGER, 19, 2, 18), helper.spawn(EntityType.VILLAGER, 20, 2, 18));
            for (int i = 0; i < people.size(); i++) {
                var villager = people.get(i);
                villager.setNoAi(true);
                var home = bell.offset(i - 1, 0, 2);
                helper.assertTrue(level.getPoiManager().existsAtPosition(
                    net.minecraft.world.entity.ai.village.poi.PoiTypes.HOME, home), "Missing bed POI");
                villager.getBrain().setMemory(MemoryModuleType.HOME,
                    net.minecraft.core.GlobalPos.of(level.dimension(), home));
            }
            var clock = new long[1];
            var data = new RegistryData();
            try (var runtime = new WorldRuntime(data, () -> clock[0], UUID::randomUUID)) {
                var tracker = new Residents(runtime);
                people.forEach(v -> tracker.join(v, false, 1));
                var head = bell.south(2);

                helper.assertTrue(level.getEntitiesOfClass(net.minecraft.world.entity.npc.Villager.class, survey)
                    .containsAll(people), "Founders not visible in loaded survey");
                helper.assertTrue(level.getBlockState(bell).is(Blocks.BELL), "Missing founding bell");
                tracker.tick(level, 1, 1200);
                helper.assertTrue(people.stream().allMatch(v -> Founding.free(runtime.queries().representation(v.getUUID()))), "Missing candidate residents");
                clock[0]++;
                helper.assertTrue(tracker.activeCandidates() == 1, "Missing initial trial");
                var initial = level.getBlockState(head);
                level.setBlock(head, initial.setValue(BedBlock.OCCUPIED, true), 2);
                tracker.tick(level, 1, 1200);
                helper.assertTrue(tracker.activeCandidates() == 0, "Occupied bed did not interrupt trial");
                level.setBlock(head, initial, 2);
                // Advance the domain clock only. The physical scene stays fixed and fully loaded.
                long start = System.nanoTime();
                for (clock[0] = 2; clock[0] < 1200 + Founding.REQUIRED_TICKS; clock[0]++) {
                    tracker.tick(level, 1, 1200);
                }
                helper.assertTrue(runtime.settlementCount() == 0, "Interrupted proof was retained");
                tracker.tick(level, 1, 1200);
                LoggerFactory.getLogger("population").info("foundingNsPerSample={}",
                    (System.nanoTime() - start) / clock[0]);
                helper.assertTrue(runtime.settlementCount() == 1, "Village not founded");
                var village = runtime.settlements(0, 1).get(0);
                helper.assertTrue(runtime.queries().members(village.id()).size() == 3, "Missing founders");
                helper.assertTrue(village.details().orElseThrow().origin() == SettlementDetails.Origin.ARTIFICIAL,
                    "Invalid origin");
                runtime.updateTerritories(1, 1, true,
                    k -> io.github.villagernations.forge.discovery.TerritorySurvey.read(level, k), () -> true);
                helper.assertTrue(!runtime.queries().territory(village.id()).isEmpty(), "Missing bell territory");
                var restarted = RegistryData.decode(data.save(new CompoundTag()));
                var pop = restarted.population();
                helper.assertTrue(pop.census(village.id()).trackedFromFounding(), "Founding roster lost");
                people.forEach(v -> pop.leave(v.getUUID(), NpcView.Presence.DECEASED, clock[0]));
                var after = RegistryData.decode(restarted.save(new CompoundTag()));
                var empty = after.population().census(village.id());
                try (var session = new WorldRuntime(after, () -> clock[0] + 1, UUID::randomUUID)) {
                    session.updateTerritories(1, 1, true, k -> Optional.empty(), () -> true);
                    helper.assertTrue(session.queries().territory(village.id()).isEmpty(), "Destroyed land retained");
                }
                helper.assertTrue(empty.status(clock[0], 1) == PopulationView.Status.ABANDONED
                    && empty.status(clock[0] + 1, 1) == PopulationView.Status.DESTROYED, "Release timer lost");
            } finally {
                people.forEach(v -> v.discard());
                clearBeds(level, bell);
                level.setBlock(bell, Blocks.AIR.defaultBlockState(), 2);
            }
            helper.succeed();
        });
    }

    private enum Change { REMOVE_BELL, REMOVE_BEDS, ONE_SURVIVOR, SECOND_BELL }

    @GameTest(template = "district", batch = "stability")
    public static void removedBell(GameTestHelper helper) {
        verifyEstablished(helper, Change.REMOVE_BELL);
    }

    @GameTest(template = "district", batch = "stability")
    public static void removedBeds(GameTestHelper helper) {
        verifyEstablished(helper, Change.REMOVE_BEDS);
    }

    @GameTest(template = "district", batch = "stability")
    public static void survivingFounder(GameTestHelper helper) {
        verifyEstablished(helper, Change.ONE_SURVIVOR);
    }

    @GameTest(template = "district", batch = "stability")
    public static void additionalBell(GameTestHelper helper) {
        verifyEstablished(helper, Change.SECOND_BELL);
    }

    private static SettlementId found(WorldRuntime runtime, BlockPos bell, List<UUID> people) {
        var key = new ChunkKey("minecraft:overworld", bell.getX() >> 4, bell.getZ() >> 4);
        var site = new VillageSite(key, "villagernations:bell/test", bell.getX(), bell.getY(), bell.getZ());
        var proof = new Founding();
        // Replay the qualifying interval without repeating the physical POI benchmark.
        for (long tick = 0; tick < Founding.REQUIRED_TICKS; tick++) {
            proof.observe(tick, people.size(), 3, true, false);
        }
        return runtime.found(proof, site, people, 3, true, false).orElseThrow().id();
    }

    private static void verifyEstablished(GameTestHelper helper, Change change) {
        var level = helper.getLevel();
        var bell = buildVillage(helper);
        var second = bell.east(3);
        var clock = new long[]{Founding.REQUIRED_TICKS};
        var data = new RegistryData();
        var people = new ArrayList<net.minecraft.world.entity.npc.Villager>();
        try (var runtime = new WorldRuntime(data, () -> clock[0], UUID::randomUUID)) {
            var tracker = new Residents(runtime);
            for (int i = 0; i < 3; i++) {
                var v = helper.spawn(EntityType.VILLAGER, 18 + i, 2, 18);
                people.add(v);
                tracker.join(v, false, 1);
            }
            tracker.tick(level, 1, 1200);
            var id = found(runtime, bell, people.stream().map(v -> v.getUUID()).toList());
            runtime.updateTerritories(1, 200, true, k -> TerritorySurvey.read(level, k), () -> true);
            var land = runtime.queries().territory(id);
            helper.assertTrue(!land.isEmpty(), "Missing starting land");
            switch (change) {
                case REMOVE_BELL -> level.setBlock(bell, Blocks.AIR.defaultBlockState(), 2);
                case REMOVE_BEDS -> clearBeds(level, bell);
                case ONE_SURVIVOR -> {
                    for (var v : people.subList(0, 2)) {
                        // kill() delays removal until the death animation completes.
                        v.remove(net.minecraft.world.entity.Entity.RemovalReason.KILLED);
                        tracker.leave(v);
                    }
                }
                case SECOND_BELL -> {
                    level.setBlock(second, Blocks.BELL.defaultBlockState(), 2);
                    helper.assertTrue(level.getBlockState(second).is(Blocks.BELL), "Missing additional bell");
                    // Inside the second bell's range but outside the first center's membership radius.
                    for (int i = 0; i < 3; i++) {
                        var v = helper.spawn(EntityType.VILLAGER, 37, 2, 19 + i);
                        people.add(v);
                        tracker.join(v, false, 1);
                    }
                }
            }
            for (long elapsed = 0; elapsed <= Founding.REQUIRED_TICKS; elapsed++, clock[0]++) {
                tracker.tick(level, 1, 1200);
                if (elapsed % 24000 != 0) continue;
                runtime.updateTerritories(1, 200, true, k -> TerritorySurvey.read(level, k), () -> true);
                checkEstablished(helper, runtime, id, land, change);
            }
            var reload = RegistryData.decode(data.save(new CompoundTag()));
            try (var session = new WorldRuntime(reload, () -> clock[0], UUID::randomUUID)) {
                checkEstablished(helper, session, id, land, change);
            }
        } finally {
            people.forEach(v -> v.discard());
            clearBeds(level, bell);
            level.setBlock(bell, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(second, Blocks.AIR.defaultBlockState(), 2);
        }
        helper.succeed();
    }

    private static void checkEstablished(GameTestHelper helper, WorldRuntime runtime, SettlementId id,
                                         List<ChunkKey> land, Change change) {
        var api = runtime.queries();
        helper.assertTrue(runtime.settlementCount() == 1 && api.settlement(id).isPresent(), "Identity changed");
        var census = api.population(id).orElseThrow();
        helper.assertTrue(census.total() == (change == Change.ONE_SURVIVOR ? 1 : 3)
            && census.status(runtime.tick(), 1) == PopulationView.Status.ACTIVE, "Unexpected census " + census);
        helper.assertTrue(runtime.validTerritories() && api.territory(id).containsAll(land)
            && land.stream().allMatch(k -> api.owner(k).orElseThrow().owner().equals(id)), "Lost original land");
    }

    @GameTest(template = "room")
    public static void lateNaturalCenter(GameTestHelper helper) {
        var data = new RegistryData();
        var clock = new long[]{Founding.REQUIRED_TICKS};
        var founders = List.of(new UUID(1, 1), new UUID(1, 2), new UUID(1, 3));
        var center = new ChunkKey("minecraft:overworld", -1, 0);
        var site = new VillageSite(new ChunkKey("minecraft:overworld", -2, 0),
            "minecraft:village_plains", -8, 64, 8);
        SettlementId first;
        SettlementId late;
        var resident = new UUID(2, 1);
        NpcId npc;
        var alternative = new ChunkKey("minecraft:overworld", -1, 1);
        CompoundTag saved;
        try (var runtime = new WorldRuntime(data, () -> clock[0], UUID::randomUUID)) {
            founders.forEach(v -> data.population().join(v, Optional.empty(), Optional.empty()).orElseThrow());
            first = found(runtime, new BlockPos(8, 64, 8), founders);
            runtime.updateTerritories(1, 200, true, k -> Optional.empty(), () -> true);
            helper.assertTrue(runtime.queries().territory(first).size() == 1
                && runtime.queries().owner(center).isEmpty(), "Center already occupied at founding");
            clock[0] += 200;
            runtime.updateTerritories(1, 200, true, k -> Optional.empty(), () -> true);
            helper.assertTrue(runtime.queries().owner(center).orElseThrow().owner().equals(first), "No expansion");
            var village = runtime.observe(site).orElseThrow();
            late = village.id();
            helper.assertTrue(village.details().orElseThrow().origin() == SettlementDetails.Origin.NATURAL
                && village.details().orElseThrow().centerChunk().equals(center), "Wrong natural center");
            npc = data.population().join(resident, Optional.empty(), Optional.of(late)).orElseThrow().id();
            helper.assertTrue(runtime.updateTerritories(1, 200, true, k -> k.equals(alternative)
                ? Optional.of(new Territories.Evidence(0, true)) : Optional.empty(), () -> true) == 1
                && runtime.queries().territory(late).equals(List.of(alternative)) && runtime.validTerritories(),
                "Missing alternative start");
            helper.assertTrue(runtime.queries().owner(center).orElseThrow().owner().equals(first), "Center taken");
            saved = data.save(new CompoundTag());
        }
        helper.assertTrue(saved.getInt("schemaVersion") == RegistryData.SCHEMA_VERSION, "Unexpected schema change");
        var reload = RegistryData.decode(saved);
        helper.assertTrue(reload.save(new CompoundTag()).equals(saved), "Territory save changed on reload");
        try (var runtime = new WorldRuntime(reload, () -> clock[0], UUID::randomUUID)) {
            var api = runtime.queries();
            helper.assertTrue(runtime.observe(site).isEmpty() && runtime.settlementCount() == 2
                && api.population(late).orElseThrow().total() == 1, "Late village lost or duplicated");
            helper.assertTrue(runtime.updateTerritories(1, 200, true, k -> Optional.empty(), () -> true) == 0,
                "Repeated a completed cycle");
            helper.assertTrue(api.territory(late).equals(List.of(alternative))
                && api.settlement(late).orElseThrow().details().orElseThrow().centerChunk().equals(center),
                "Territory start replaced the geographic center");
            for (int i = 0; i < 3; i++) {
                clock[0] += 200;
                helper.assertTrue(runtime.updateTerritories(1, 200, false, k -> Optional.empty(), () -> true) == 2,
                    "Missing scheduled check");
                helper.assertTrue(runtime.validTerritories() && api.territory(late).equals(List.of(alternative))
                    && api.owner(center).orElseThrow().owner().equals(first), "Overlapping land");
            }
            founders.forEach(v -> reload.population().leave(v, NpcView.Presence.DECEASED, clock[0]));
            clock[0] += 200;
            runtime.updateTerritories(1, 200, false, k -> Optional.empty(), () -> true);
            helper.assertTrue(api.territory(first).isEmpty() && api.owner(center).isEmpty(), "Automatic transfer");
            clock[0] += 200;
            runtime.updateTerritories(1, 200, true, k -> Optional.of(
                new Territories.Evidence(k.equals(alternative) ? 4 : 0, k.equals(center))), () -> true);
            helper.assertTrue(runtime.validTerritories() && api.territory(late).equals(List.of(alternative, center))
                && api.owner(center).orElseThrow().owner().equals(late), "Connected expansion missed center");
            var row = api.representation(resident).orElseThrow();
            helper.assertTrue(row.id().equals(npc) && row.settlement().orElseThrow().equals(late),
                "Expansion changed resident identity or membership");
        }
        helper.succeed();
    }

    private static void clearBeds(net.minecraft.server.level.ServerLevel level, BlockPos center) {
        for (int x = -1; x <= 1; x++) {
            for (int z = 1; z <= 2; z++) level.setBlock(center.offset(x, 0, z), Blocks.AIR.defaultBlockState(), 2);
        }
    }

    @GameTest(template = "district", batch = "density")
    public static void crowdedBells(GameTestHelper helper) {
        var level = helper.getLevel();
        var center = helper.absolutePos(new BlockPos(20, 2, 20));
        var bells = new ArrayList<BlockPos>();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) level.setBlock(center.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        }
        for (int i = 0; i < 20; i++) {
            var pos = center.offset(i % 5 - 2, 0, i / 5 - 3);
            bells.add(pos);
            level.setBlock(pos, Blocks.BELL.defaultBlockState(), 2);
        }
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        for (int x = -1; x <= 1; x++) {
            level.setBlock(center.offset(x, 0, 1), bed.setValue(BedBlock.PART, BedPart.FOOT), 2);
            level.setBlock(center.offset(x, 0, 2), bed.setValue(BedBlock.PART, BedPart.HEAD), 2);
        }
        helper.runAfterDelay(3, () -> {
            var people = new ArrayList<net.minecraft.world.entity.npc.Villager>();
            var clock = new long[1];
            try (var runtime = new WorldRuntime(new RegistryData(), () -> clock[0], UUID::randomUUID)) {
                var tracker = new Residents(runtime);
                for (int i = 0; i < 128; i++) {
                    var v = helper.spawn(EntityType.VILLAGER, 20, 2, 20);
                    v.setNoAi(true);
                    if (i < 3) v.getBrain().setMemory(MemoryModuleType.HOME,
                        net.minecraft.core.GlobalPos.of(level.dimension(), center.offset(i - 1, 0, 2)));
                    people.add(v);
                    tracker.join(v, false, 1);
                }
                long[] samples = new long[400];
                long retry = 0;
                for (int i = -80; i < samples.length; i++, clock[0]++) {
                    long start = System.nanoTime();
                    tracker.tick(level, 1, 40);
                    if (i >= 0) {
                        samples[i] = System.nanoTime() - start;
                        if (i % 40 == 0) retry += samples[i];
                        helper.assertTrue(tracker.activeCandidates() == 16, "Active candidate count");
                    }
                }
                Arrays.sort(samples);
                LoggerFactory.getLogger("population").info("loadProfile active={} medianNs={} p95Ns={} retryMeanNs={}",
                    tracker.activeCandidates(), samples[200], samples[379], retry / 10);
                helper.assertTrue(runtime.settlementCount() == 0, "Early founding");
                helper.assertTrue(tracker.waitingCandidates() == 4 && tracker.queuedResidents() == people.size(),
                    "Queue sizes: " + tracker.waitingCandidates() + " bells, " + tracker.queuedResidents() + " NPCs");
                tracker.join(people.get(0), true, 1);
                helper.assertTrue(tracker.queuedResidents() == people.size(), "Replay duplicated queued resident");
                bells.sort(null);
                for (int i = 0; i < 16; i++) level.setBlock(bells.get(i), Blocks.AIR.defaultBlockState(), 2);
                // No retry scans. Only already queued sites can fill the newly vacant slots.
                tracker.tick(level, 1, 1200);
                clock[0]++;
                tracker.tick(level, 1, 1200);
                helper.assertTrue(tracker.activeCandidates() == 4 && tracker.waitingCandidates() == 0,
                    "Waiting sites starved");
                people.forEach(tracker::leave);
                clock[0]++;
                tracker.tick(level, 1, 1200);
                helper.assertTrue(tracker.queuedResidents() == 0 && tracker.activeCandidates() == 0, "Queue leak");
            } finally {
                people.forEach(v -> v.discard());
                clearBeds(level, center);
                bells.forEach(pos -> level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2));
            }
            helper.succeed();
        });
    }

    @GameTest(template = "room")
    public static void serialization(GameTestHelper helper) throws IOException {
        for (int count : List.of(10, 50, 100, 1000)) {
            var data = new RegistryData();
            data.save(new WorldSnapshot(new UUID(42, 1), 0, List.of()));
            for (int i = 0; i < count; i++) {
                var id = create(data, new BlockPos(i * 128, 64, 0), "site" + i);
                for (int j = 0; j < 10; j++) {
                    data.population().join(new UUID(i, j), Optional.empty(), Optional.of(id)).orElseThrow();
                }
            }
            long[] times = new long[5];
            int size = 0;
            for (int i = -1; i < times.length; i++) {
                var out = new ByteArrayOutputStream();
                long start = System.nanoTime();
                NbtIo.writeCompressed(data.save(new CompoundTag()), out);
                if (i >= 0) times[i] = System.nanoTime() - start;
                size = out.size();
            }
            Arrays.sort(times);
            LoggerFactory.getLogger("population").info("sites={} compressedBytes={} medianNs={}", count, size, times[2]);
            helper.assertTrue(RegistryData.decode(data.save(new CompoundTag())).population().snapshot().size()
                == count * 10, "Census lost on reload");
        }
        helper.succeed();
    }
}
