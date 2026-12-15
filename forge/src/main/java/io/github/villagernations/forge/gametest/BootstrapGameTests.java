package io.github.villagernations.forge.gametest;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.villagernations.api.ApiModule;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.CoreModule;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.VillageSite;
import io.github.villagernations.api.model.ChunkKey;
import net.minecraft.nbt.Tag;
import io.github.villagernations.forge.discovery.VillageDiscovery;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.structures.SwampHutPiece;
import net.minecraft.util.RandomSource;
import io.github.villagernations.forge.VillagerNationsMod;
import io.github.villagernations.forge.persistence.RegistryData;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(VillagerNationsMod.MOD_ID)
public final class BootstrapGameTests {
    private BootstrapGameTests() {
    }

    @GameTest(template = "empty")
    public static void bootstrapStarts(GameTestHelper helper) {
        ModList mods = ModList.get();
        helper.assertTrue(mods.isLoaded(VillagerNationsMod.MOD_ID), "Villager Nations missing");
        helper.assertTrue(mods.isLoaded("guardvillagers"), "Guard Villagers missing");
        helper.assertTrue(ApiModule.packageName().equals("io.github.villagernations.api"), "API missing");
        helper.assertTrue(CoreModule.packageName().equals("io.github.villagernations.core"), "Core missing");
        var server = helper.getLevel().getServer();
        var api = VillagerNationsMod.api(server).orElseThrow();
        var before = api.snapshot();
        var dispatcher = server.getCommands().getDispatcher();
        var operator = server.createCommandSourceStack().withPermission(4);
        for (String command : List.of("vn debug", "vn validate", "vn debug", "vn settlement list")) {
            try {
                helper.assertTrue(dispatcher.execute(command, operator) == 1, "Operator command failed");
            } catch (CommandSyntaxException failure) {
                throw new AssertionError(command, failure);
            }
            try {
                dispatcher.execute(command, operator.withPermission(1));
                helper.fail("Unprivileged command accepted");
            } catch (CommandSyntaxException denied) {
                helper.assertTrue(denied.getCursor() == 0, "Command should be hidden");
            }
        }
        for (String command : List.of("vn settlement create", "vn settlement info 00000000-0000-0000-0000-000000000001")) {
            try {
                dispatcher.execute(command, operator.withPermission(1));
                helper.fail("Settlement command exposed");
            } catch (CommandSyntaxException denied) {
                helper.assertTrue(denied.getCursor() == 0, "Permission check bypassed");
            }
        }
        helper.assertTrue(before.equals(api.snapshot()), "Diagnostics changed registry");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void registryPersistence(GameTestHelper helper) {
        var data = new RegistryData();
        var id = new SettlementId(new UUID(1, 2));
        var entry = new SettlementView(id, "Тест");
        var state = new WorldSnapshot(new UUID(3, 4), 42, List.of(entry));
        data.save(state);
        helper.assertTrue(data.isDirty(), "Initial save must be dirty");
        var encoded = data.save(new CompoundTag());
        var restored = RegistryData.decode(encoded);
        helper.assertTrue(restored.load().orElseThrow().equals(state), "NBT round trip failed");
        helper.assertTrue(!restored.isDirty(), "Loading marked registry dirty");
        restored.save(state);
        helper.assertTrue(!restored.isDirty(), "No-op marked registry dirty");
        var future = encoded.copy();
        future.putInt("schemaVersion", RegistryData.SCHEMA_VERSION + 1);
        reject(helper, future);
        var missing = encoded.copy();
        missing.remove("schemaVersion");
        reject(helper, missing);
        var corrupt = encoded.copy();
        corrupt.putString("settlements", "bad");
        reject(helper, corrupt);
        try {
            restored.save(new WorldSnapshot(state.worldId(), 42, List.of(entry, entry)));
            helper.fail("Duplicate ID accepted");
        } catch (IllegalArgumentException expected) {
            helper.assertTrue(!restored.isDirty() && restored.load().orElseThrow().equals(state),
                "Rejected update was not atomic");
        }
        restored.save(new WorldSnapshot(state.worldId(), 42, List.of()));
        helper.assertTrue(restored.isDirty(), "Changed registry was not marked dirty");
        helper.assertTrue(data.load().orElseThrow().equals(state), "Registries share mutable state");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void migrateAndRediscover(GameTestHelper helper) {
        var old = new CompoundTag();
        old.putInt("schemaVersion", 1);
        old.putUUID("worldId", new UUID(3, 4));
        old.putLong("createdAtTick", 10);
        var entries = new net.minecraft.nbt.ListTag();
        var legacy = new CompoundTag();
        legacy.putUUID("id", new UUID(5, 6));
        legacy.putString("name", "Исходное");
        entries.add(legacy);
        old.put("settlements", entries);
        var data = RegistryData.decode(old);
        helper.assertTrue(data.isDirty() && old.getInt("schemaVersion") == 1, "Migration mutated input");
        var site = new VillageSite(new ChunkKey("minecraft:overworld", -2, 5), "minecraft:village_taiga", -20, 72, 81);
        data.setDirty(false);
        try (var runtime = new WorldRuntime(data, () -> 20, UUID::randomUUID)) {
            var view = runtime.observe(site).orElseThrow();
            helper.assertTrue(data.isDirty(), "Observation was not persisted");
            var snapshot = runtime.queries().snapshot();
            helper.assertTrue(snapshot.settlements().get(0).equals(new SettlementView(
                new SettlementId(legacy.getUUID("id")), "Исходное")), "Lost legacy identity");
            var encoded = data.save(new CompoundTag());
            var reload = RegistryData.decode(encoded);
            try (var restart = new WorldRuntime(reload, () -> 30, UUID::randomUUID,
                    event -> helper.fail("Registration replayed"))) {
                helper.assertTrue(restart.observe(site).isEmpty() && !reload.isDirty(), "Duplicate registration");
                helper.assertTrue(restart.queries().snapshot().equals(snapshot), "Metadata lost");
                helper.assertTrue(restart.queries().centeredIn(view.details().orElseThrow().centerChunk())
                    .equals(List.of(view)), "Center index missing");
            }
            var records = encoded.getList("settlements", Tag.TAG_COMPOUND);
            var duplicate = records.getCompound(1).copy();
            duplicate.putUUID("id", new UUID(7, 8));
            duplicate.putString("name", "Другое");
            records.add(duplicate);
            reject(helper, encoded);
            records.remove(2);
            records.getCompound(1).getCompound("details").remove("rgb");
            reject(helper, encoded);
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void partialVillage(GameTestHelper helper) {
        var level = helper.getLevel();
        var registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var village = registry.getOrThrow(BuiltinStructures.VILLAGE_PLAINS);
        var hut = registry.getOrThrow(BuiltinStructures.SWAMP_HUT);
        var pos = new ChunkPos(-5, 6);
        var origin = new LevelChunk(level, pos);
        var edge = new LevelChunk(level, new ChunkPos(-4, 6));
        edge.addReferenceForStructure(village, pos.toLong());
        // A detached piece supplies bounds only. No chunk is placed in the world's chunk source.
        var bounds = new PiecesContainer(List.of(new SwampHutPiece(RandomSource.create(7),
            pos.getMinBlockX(), pos.getMinBlockZ())));
        origin.setStartForStructure(hut, new StructureStart(hut, pos, 0, bounds));
        helper.assertTrue(VillageDiscovery.sites(origin).isEmpty(), "Non-village accepted");
        origin.setStartForStructure(village, StructureStart.INVALID_START);
        helper.assertTrue(VillageDiscovery.sites(origin).isEmpty(), "Invalid start accepted");
        origin.setStartForStructure(village, new StructureStart(village, pos, 0, bounds));
        for (var order : List.of(List.of(edge, origin), List.of(origin, edge))) {
            var data = new RegistryData();
            try (var runtime = new WorldRuntime(data, () -> 1, UUID::randomUUID)) {
                helper.assertTrue(runtime.queries().snapshot().settlements().isEmpty(), "Non-empty world");
                for (var chunk : order) VillageDiscovery.sites(chunk).forEach(runtime::observe);
                helper.assertTrue(VillageDiscovery.sites(edge).isEmpty(), "Reference triggered registration");
                VillageDiscovery.sites(origin).forEach(runtime::observe);
                var rows = runtime.queries().snapshot().settlements();
                helper.assertTrue(rows.size() == 1 && rows.get(0).details().orElseThrow().start().chunkX() == pos.x,
                    "Partial discovery duplicated or lost the start");
            }
        }
        helper.succeed();
    }

    private static void reject(GameTestHelper helper, CompoundTag input) {
        var copy = input.copy();
        try {
            RegistryData.decode(input);
            helper.fail("Invalid schema accepted");
        } catch (IllegalArgumentException expected) {
            helper.assertTrue(input.equals(copy), "Invalid input modified");
        }
    }
}
