package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.Reputation;
import io.github.villagernations.core.domain.VillageSite;
import io.github.villagernations.forge.VillagerNationsMod;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;
import net.minecraftforge.gametest.GameTestHolder;

@GameTestHolder(VillagerNationsMod.MOD_ID)
public final class RegistryGameTests {
    private RegistryGameTests() {}

    /** Keep the original NBT migration and malformed-input fixtures independent of the current writer. */
    public static CompoundTag legacy(RegistryData data) {
        var tag = data.sites();
        tag.putInt("schemaVersion", 9);
        tag.put("population", data.people().get("population"));
        var state = data.registry().orElseThrow();
        write(tag, state.reputation());
        DiplomacyTags.write(tag, state.snapshot(), state.diplomacy());
        return tag;
    }

    private static void write(CompoundTag root, Reputation ledger) {
        root.putLong("reputationSequence", ledger.sequence());
        var rows = new ListTag();
        ledger.snapshot().entrySet().forEach(e -> {
                var tag = new CompoundTag();
                var value = e.getValue();
                tag.putUUID("player", e.getKey().player().value());
                tag.putUUID("settlement", e.getKey().settlement().value());
                tag.putInt("score", value.score());
                tag.putInt("remainder", value.remainder());
                tag.putLong("tick", value.tick());
                tag.putInt("trades", value.trades());
                tag.putInt("gifts", value.gifts());
                tag.putBoolean("cured", value.cured());
                tag.putBoolean("defended", value.defended());
                var events = new ListTag();
                value.events().stream().sorted().forEach(id -> events.add(NbtUtils.createUUID(id)));
                tag.put("events", events);
                rows.add(tag);
            });
        root.put("reputations", rows);
    }

    @FunctionalInterface
    private interface Scenario {
        void run(Path path) throws IOException;
    }

    private static void isolated(GameTestHelper h, Scenario scenario) {
        try {
            var dir = Files.createTempDirectory("vn-storage-");
            try {
                scenario.run(dir.resolve("registry.dat"));
            } finally {
                try (var files = Files.list(dir)) {
                    for (var file : files.toList()) Files.delete(file);
                }
                Files.delete(dir);
            }
            h.succeed();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static CompoundTag read(Path path) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            return NbtIo.read(in).getCompound("data");
        }
    }

    private static CompoundTag commit(GameTestHelper h, Path path, RegistryData data) throws IOException {
        h.assertTrue(data.isDirty(), "Missing dirty change");
        data.save(path.toFile());
        var disk = read(path);
        h.assertTrue(!data.isDirty() && disk.equals(data.save(new CompoundTag())), "Stale cached section");
        h.assertTrue(legacy(data).equals(legacy(RegistryData.decode(disk))), "Canonical state changed");
        return disk;
    }

    private static void reject(GameTestHelper h, CompoundTag tag) {
        var before = tag.copy();
        try {
            RegistryData.decode(tag);
            h.fail("Invalid manifest accepted");
        } catch (IllegalArgumentException expected) {
            h.assertTrue(before.equals(tag), "Migration edited input");
        }
    }

    @GameTest(template = "empty")
    public static void dirtySections(GameTestHelper h) {
        isolated(h, path -> {
            var data = new RegistryData();
            try (var r = new WorldRuntime(data, () -> 20, UUID::randomUUID)) {
                commit(h, path, data);
                var site = new VillageSite(new ChunkKey("minecraft:overworld", 1, 0), "minecraft:village_plains", 16, 64, 0);
                var id = r.observe(site).orElseThrow().id();
                var registered = commit(h, path, data);
                r.updateTerritories(0, 200, false, k -> Optional.empty(), () -> true);
                commit(h, path, data);
                var pop = r.populationStore();
                var npc = new UUID(42, 1);
                pop.join(npc, Optional.empty(), Optional.of(id)).orElseThrow();
                commit(h, path, data);
                pop.leave(npc, NpcView.Presence.UNLOADED, 20);
                h.assertTrue(!data.isDirty(), "Transient unload dirtied census");
                var guard = new UUID(42, 2);
                pop.convert(npc, guard, NpcView.Form.GUARD).orElseThrow();
                commit(h, path, data);
                pop.leave(guard, NpcView.Presence.DECEASED, 20);
                commit(h, path, data);
                r.updateDiplomacy(() -> true);
                var before = commit(h, path, data);
                var pair = new Reputation.Pair(new PlayerId(new UUID(33, 3)), id);
                var action = new Reputation.Action(new UUID(9, 8), 20, pair, Reputation.Cause.TRADE);
                r.record(action).orElseThrow();
                r.record(new Reputation.Action(new UUID(9, 9), 20, pair, Reputation.Cause.CURE)).orElseThrow();
                var after = commit(h, path, data);
                h.assertTrue(read(RegistryFile.backup(path)).equals(before), "Lost previous generation");
                for (String section : List.of("sites", "people", "politics")) {
                    h.assertTrue(before.get(section).equals(after.get(section)), "Unexpected collateral mutation");
                }
                h.assertTrue(r.record(action).isEmpty() && !data.isDirty(), "Duplicate action dirtied registry");
                data.save(path.toFile());
                h.assertTrue(read(path).equals(after), "Clean save advanced generation");
                var mixed = after.copy();
                mixed.put("ledger", before.get("ledger"));
                reject(h, mixed);
                mixed = after.copy();
                mixed.putLong("generation", registered.getLong("generation"));
                reject(h, mixed);
                for (String section : List.of("sites", "people", "politics", "ledger", "checksum")) {
                    var partial = after.copy();
                    partial.remove(section);
                    reject(h, partial);
                }
                after.getByteArray("ledger")[0] ^= 1;
                reject(h, after);
                var original = legacy(data);
                var migrated = RegistryData.decode(original);
                h.assertTrue(migrated.isDirty() && original.equals(legacy(migrated)), "Legacy ledger changed");
                var restored = RegistryData.decode(migrated.save(new CompoundTag()));
                try (var reopened = new WorldRuntime(restored, () -> 20, UUID::randomUUID)) {
                    h.assertTrue(reopened.record(action).isEmpty() && !restored.isDirty(), "Token lost on reopen");
                }
            }
        });
    }

    @GameTest(template = "empty")
    public static void publicationFailures(GameTestHelper h) {
        isolated(h, path -> {
            var phase = new int[1];
            var store = new RegistryFile((from, to) -> {
                if (to.equals(path) && phase[0] == 1) {
                    throw new AtomicMoveNotSupportedException("tmp", "target", "unavailable");
                }
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                if (to.equals(path) && phase[0] == 2) throw new IOException("interrupted after switch");
            });
            var data = new RegistryData(store);
            data.save(new WorldSnapshot(new UUID(0, 1), 0, List.of()));
            var first = commit(h, path, data);
            for (int length : new int[]{0, 32, 80000}) {
                try {
                    store.publish(path, out -> {
                        out.write(new byte[length]);
                        throw new IOException("simulated disk full");
                    });
                    h.fail("Interrupted encoder reported success");
                } catch (IOException expected) {
                    h.assertTrue(read(path).equals(first), "Partial write visible");
                }
            }
            for (int i = 0; i < 1000; i++) data.markChanged();
            phase[0] = 1;
            try {
                data.save(path.toFile());
                h.fail("Failed atomic move reported success");
            } catch (UncheckedIOException expected) {
                h.assertTrue(data.isDirty() && read(path).equals(first), "Failed publish cleared dirty");
            }
            phase[0] = 0;
            var second = commit(h, path, data);
            h.assertTrue(second.getLong("generation") == 2, "Requests not coalesced");
            phase[0] = 2;
            data.markChanged();
            try {
                data.save(path.toFile());
                h.fail("Interruption reported success");
            } catch (UncheckedIOException expected) {
                h.assertTrue(data.isDirty() && read(RegistryFile.backup(path)).equals(second)
                    && read(path).getLong("generation") == 3, "Switch left no valid generation");
            }
            var newest = RegistryData.decode(read(path));
            h.assertTrue(newest.load().equals(data.load()), "Interrupted restart lost state");
            Files.write(path, new byte[]{1, 2});
            h.assertTrue(!RegistryFile.absent(path) && read(RegistryFile.backup(path)).equals(second),
                "Corruption lost backup");
            Files.delete(path);
            h.assertTrue(!RegistryFile.absent(path), "Orphan backup treated as new world");
        });
    }

    @GameTest(template = "empty")
    public static void newerMutationSurvivesPublish(GameTestHelper h) {
        isolated(h, path -> {
            var pending = new ArrayDeque<Runnable>();
            var data = new RegistryData(new RegistryFile((from, to) -> {
                if (to.equals(path) && !pending.isEmpty()) pending.remove().run();
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }));
            try (var r = new WorldRuntime(data, () -> 10, UUID::randomUUID)) {
                pending.add(() -> r.observe(new VillageSite(new ChunkKey("minecraft:overworld", 5, 5),
                    "minecraft:village_plains", 80, 64, 80)).orElseThrow());
                data.save(path.toFile());
                var initial = RegistryData.decode(read(path)).load().orElseThrow();
                h.assertTrue(initial.settlements().isEmpty() && data.isDirty(), "New mutation incorrectly acknowledged");
                commit(h, path, data);
                h.assertTrue(RegistryData.decode(read(path)).load().orElseThrow().settlements().size() == 1,
                    "Retry lost newer revision");
            }
        });
    }
}
