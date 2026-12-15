package io.github.villagernations.forge.gametest;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.VillageSite;
import io.github.villagernations.forge.VillagerNationsMod;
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
            var old = source.save(new CompoundTag());
            old.putInt("schemaVersion", 2);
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
            helper.assertTrue(dead.population().census(owner).emptySince().orElseThrow() == 10, "Last death lost");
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

    @GameTest(template = "room", batch = "founding")
    public static void occupiedBedsAndFormation(GameTestHelper helper) {
        var level = helper.getLevel();
        var bell = helper.absolutePos(new BlockPos(4, 2, 4));
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) level.setBlock(bell.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 2);
        }
        level.setBlock(bell, Blocks.BELL.defaultBlockState(), 2);
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        for (int x = -1; x <= 1; x++) {
            level.setBlock(bell.offset(x, 0, 1), bed.setValue(BedBlock.PART, BedPart.FOOT), 2);
            level.setBlock(bell.offset(x, 0, 2), bed.setValue(BedBlock.PART, BedPart.HEAD), 2);
        }
        helper.runAfterDelay(3, () -> {
            // Keep the fixture independent of AI wandering in from previous batches. A founding
            // villager may already own a HOME ticket even though the bed is physically empty.
            var people = List.of(helper.spawn(EntityType.VILLAGER, 2, 2, 2),
                helper.spawn(EntityType.VILLAGER, 3, 2, 2), helper.spawn(EntityType.VILLAGER, 4, 2, 2));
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
            try (var runtime = new WorldRuntime(new RegistryData(), () -> clock[0], UUID::randomUUID)) {
                var tracker = new Residents(runtime);
                people.forEach(v -> tracker.join(v, false, 1));
                var head = bell.south(2);

                tracker.tick(level, 1, 1200);
                helper.assertTrue(people.stream().allMatch(v -> Founding.free(runtime.queries().representation(v.getUUID()))), "Missing candidate residents");
                clock[0]++;
                var initial = level.getBlockState(head);
                level.setBlock(head, initial.setValue(BedBlock.OCCUPIED, true), 2);
                tracker.tick(level, 1, 1200);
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
            } finally {
                people.forEach(v -> v.discard());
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
