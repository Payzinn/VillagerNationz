package io.github.villagernations.forge.gametest;

import static io.github.villagernations.forge.persistence.RegistryGameTests.legacy;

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
import io.github.villagernations.forge.discovery.TerritorySurvey;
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
        for (String command : List.of("vn debug", "vn validate", "vn debug", "vn settlement list",
                "vn territory info", "vn territory validate", "vn territory debug", "vn diplomacy debug",
                "vn faction list", "vn faction debug", "vn events")) {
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
        for (String command : List.of("vn diplomacy info 00000000-0000-0000-0000-000000000001",
                "vn diplomacy info 00000000-0000-0000-0000-000000000001 00000000-0000-0000-0000-000000000002",
                "vn faction info 00000000-0000-0000-0000-000000000001",
                "vn settlement create", "vn settlement info 00000000-0000-0000-0000-000000000001")) {
            try {
                dispatcher.execute(command, operator.withPermission(1));
                helper.fail("Settlement command exposed");
            } catch (CommandSyntaxException denied) {
                helper.assertTrue(denied.getCursor() == 0, "Permission check bypassed");
            }
        }
        var hidden = dispatcher.parse("vn fac", operator.withPermission(1));
        helper.assertTrue(dispatcher.getCompletionSuggestions(hidden).join().isEmpty(), "Faction suggestions leaked");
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
            encoded = legacy(data);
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

    @GameTest(template = "empty")
    public static void territoryMigration(GameTestHelper helper) {
        var level = helper.getLevel();
        var key = new ChunkKey(level.dimension().location().toString(), 600000, -600000);
        var source = level.getChunkSource();
        helper.assertTrue(source.getChunkNow(key.chunkX(), key.chunkZ()) == null, "Expected unloaded test site");
        int before = source.getLoadedChunksCount();
        var data = new RegistryData();
        SettlementId id;
        var entity = new UUID(72, 1);
        try (var runtime = new WorldRuntime(data, () -> 100, UUID::randomUUID)) {
            id = runtime.observe(new VillageSite(key, "minecraft:village_plains",
                key.chunkX() * 16, 64, key.chunkZ() * 16)).orElseThrow().id();
            for (int i = 1; i <= 8; i++) {
                runtime.populationStore().join(new UUID(72, i), java.util.Optional.empty(), java.util.Optional.of(id));
            }
        }
        var previous = legacy(data);
        previous.putInt("schemaVersion", 4);
        previous.remove("diplomacy");
        previous.getList("settlements", Tag.TAG_COMPOUND).getCompound(0).remove("territory");
        var migrated = RegistryData.decode(previous);
        helper.assertTrue(migrated.isDirty() && previous.getInt("schemaVersion") == 4, "Migration did not isolate input");
        long[] time = {100};
        try (var runtime = new WorldRuntime(migrated, () -> time[0], UUID::randomUUID)) {
            runtime.updateTerritories(0, 200, true, k -> TerritorySurvey.read(level, k), () -> true);
            helper.assertTrue(runtime.queries().territory(id).equals(List.of(key)), "Missing initial territory");
        }
        var saved = migrated.save(new CompoundTag());
        var reopened = RegistryData.decode(saved);
        try (var runtime = new WorldRuntime(reopened, () -> time[0], UUID::randomUUID)) {
            var api = runtime.queries();
            helper.assertTrue(api.owner(key).orElseThrow().owner().equals(id), "Missing restored owner");
            helper.assertTrue(runtime.updateTerritories(0, 200, true, k -> TerritorySurvey.read(level, k),
                () -> true) == 0 && !reopened.isDirty(), "Repeated completed cycle");
            time[0] += 200;
            runtime.updateTerritories(0, 200, true, k -> TerritorySurvey.read(level, k), () -> true);
            helper.assertTrue(api.territory(id).size() == 2 && reopened.isDirty(), "Offline expansion lost");
            helper.assertTrue(api.representation(entity).orElseThrow().settlement().orElseThrow().equals(id),
                "Ownership change moved a resident");
            helper.assertTrue(runtime.validTerritories() && source.getLoadedChunksCount() == before
                && source.getChunkNow(key.chunkX(), key.chunkZ()) == null, "Terrain access during simulation");
        }
        saved = legacy(migrated);
        var tag = saved.getList("settlements", Tag.TAG_COMPOUND).getCompound(0).getCompound("territory");
        helper.assertTrue(!tag.contains("alternateStart"), "Changed original schema 5 layout");
        tag.putIntArray("chunks", new int[]{key.chunkX() + 1, key.chunkZ()});
        reject(helper, saved);
        tag.putBoolean("alternateStart", true);
        tag.putIntArray("chunks", new int[]{key.chunkX() + 2, key.chunkZ()});
        reject(helper, saved);
        tag.remove("alternateStart");
        tag.putIntArray("chunks", new int[]{key.chunkX(), key.chunkZ(), key.chunkX(), key.chunkZ()});
        reject(helper, saved);
        tag.remove("due");
        reject(helper, saved);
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
