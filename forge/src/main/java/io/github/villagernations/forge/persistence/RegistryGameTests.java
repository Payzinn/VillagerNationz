package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.Reputation;
import io.github.villagernations.core.domain.GuardBook;
import io.github.villagernations.core.domain.GuardEvents;
import static io.github.villagernations.core.domain.GuardEvents.Result.*;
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
                for (String section : List.of("sites", "people", "politics", "ledger", "events", "checksum")) {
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

    private static void checksum(CompoundTag root) throws IOException {
        var crc = new java.util.zip.CRC32C();
        try (var out = new DataOutputStream(new java.util.zip.CheckedOutputStream(OutputStream.nullOutputStream(), crc))) {
            out.writeLong(root.getInt("schemaVersion"));
            out.writeLong(root.getLong("generation"));
            for (var key : List.of("sites", "people", "politics", "ledger", "events")) {
                if (!root.contains(key)) continue;
                var bytes = root.getByteArray(key);
                out.writeLong(bytes.length);
                out.write(bytes);
            }
        }
        root.putLong("checksum", crc.getValue());
    }

    private static CompoundTag previousManifest(RegistryData data, int version) throws IOException {
        var root = data.save(new CompoundTag());
        root.remove("events");
        root.putInt("schemaVersion", version);
        if (version == 10) {
            var graph = new CompoundTag();
            graph.put("diplomacy", legacy(data).get("diplomacy"));
            var bytes = new ByteArrayOutputStream();
            NbtIo.write(graph, new DataOutputStream(bytes));
            root.putByteArray("politics", bytes.toByteArray());
        }
        checksum(root);
        return root;
    }

    @GameTest(template = "empty")
    public static void guardSchemaChain(GameTestHelper h) throws IOException {
        var data = new RegistryData();
        data.save(new WorldSnapshot(new UUID(41, 5), 10, List.of(new SettlementView(
            new SettlementId(new UUID(1, 2)), "Legacy"))));
        for (int version = 1; version <= 11; version++) {
            var old = version >= 10 ? previousManifest(data, version) : legacy(data);
            old.putInt("schemaVersion", version);
            if (version < 3) old.remove("population");
            if (version < 6) {
                old.remove("reputations");
                old.remove("reputationSequence");
            }
            if (version < 8) old.remove("diplomacy");
            if (version == 8) for (var key : List.of("skipped", "alignmentTurn", "retired", "alignments"))
                old.getCompound("diplomacy").remove(key);
            var original = old.copy();
            var migrated = RegistryData.decode(old);
            var current = migrated.save(new CompoundTag());
            var copy = RegistryData.decode(current);
            h.assertTrue(old.equals(original) && migrated.isDirty() && !copy.isDirty()
                && current.getInt("schemaVersion") == 12 && current.equals(copy.save(new CompoundTag()))
                && data.load().equals(copy.load()) && copy.registry().orElseThrow().guardBook().snapshot().issued() == 0,
                "Invalid event migration from " + version);
        }
        h.succeed();
    }

    private static GuardEvents bind(WorldRuntime r, List<GuardEvents.Transition> events) {
        return r.configureGuards(() -> true, () -> 100, new GuardEvents.Witness() {
            public boolean present(NpcView npc, String dimension) { return true; }
            public boolean online(PlayerId target, String dimension) { return true; }
        }, events::add);
    }

    @GameTest(template = "empty")
    public static void guardGenerations(GameTestHelper h) {
        isolated(h, path -> {
            boolean[] fail = {false};
            var data = new RegistryData(new RegistryFile((from, to) -> {
                if (fail[0] && to.equals(path)) throw new IOException("Injected before publication");
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }));
            var events = new ArrayList<GuardEvents.Transition>();
            try (var r = new WorldRuntime(data, () -> 40, UUID::randomUUID)) {
                var home = r.observe(new VillageSite(new ChunkKey("minecraft:overworld", 4, 4),
                    "test:guards", 65, 65, 65)).orElseThrow().id();
                var g = bind(r, events);
                var people = data.population();
                var ids = List.of(new UUID(41, 1), new UUID(41, 2)).stream().map(uuid ->
                    people.join(uuid, Optional.empty(), Optional.of(home), NpcView.Form.GUARD).orElseThrow().id()).toList();
                ids.forEach(g::confirm);
                var base = commit(h, path, data);
                var request = new GuardBook.Request(g.nextKey(), home, ids, false,
                    Optional.of(new PlayerId(new UUID(1, 7))), 500);
                h.assertTrue(g.reserve(request) == RESERVED, "Missing reservation");
                var reserved = commit(h, path, data);
                for (String section : List.of("sites", "people", "politics", "ledger"))
                    h.assertTrue(base.get(section).equals(reserved.get(section)), "Collateral change to " + section);
                h.assertTrue(g.start(request.key()) == STARTED, "Missing activation");
                var active = commit(h, path, data);
                h.assertTrue(read(RegistryFile.backup(path)).equals(reserved), "Lost reserved generation");
                var damaged = active.copy();
                damaged.getByteArray("events")[0] ^= 1;
                reject(h, damaged);
                for (var bad : List.of(new NpcId(UUID.randomUUID()), ids.get(0))) {
                    var snap = data.registry().orElseThrow().guardBook().snapshot();
                    var wrong = new GuardBook.Request(request.key(), home, List.of(ids.get(0), bad), false,
                        request.target(), 500);
                    var invalid = active.copy();
                    invalid.putByteArray("events", GuardCodec.encode(new GuardBook.Snapshot(snap.issued(), snap.sequence(),
                        snap.lastTick(), snap.expired(), snap.last(), List.of(new GuardBook.Assignment(wrong, 40, true)),
                        Map.of())));
                    checksum(invalid);
                    reject(h, invalid);
                }
                for (var original : List.of(reserved, active)) {
                    var restarted = RegistryData.decode(original);
                    var recovered = new ArrayList<GuardEvents.Transition>();
                    try (var next = new WorldRuntime(restarted, () -> 4000, UUID::randomUUID)) {
                        var service = bind(next, recovered);
                        h.assertTrue(recovered.isEmpty() && service.stats().available() == 0, "Replay from disk");
                        service.tick(() -> true);
                        h.assertTrue(recovered.size() == 1 && recovered.get(0).reason() == RESTART
                            && service.stats().assigned() == 0 && service.reserve(request) == STALE, "Live stale request");
                        // The chunk lags the registry. Only one original arrives, then the second.
                        for (var id : ids) {
                            var row = restarted.population().find(id).orElseThrow();
                            restarted.population().join(row.entityId(), Optional.of(id), row.settlement(), row.form());
                            service.confirm(id);
                        }
                        h.assertTrue(service.stats().available() == 2, "Unblocked originals were lost");
                    }
                    var again = RegistryData.decode(restarted.save(new CompoundTag()));
                    try (var next = new WorldRuntime(again, () -> 4001, UUID::randomUUID)) {
                        var service = bind(next, recovered);
                        service.tick(() -> true);
                        h.assertTrue(service.reserve(new GuardBook.Request(service.nextKey(), home, ids, false,
                            request.target(), 5000)) == PAUSED && recovered.size() == 1, "Pause or final lost");
                    }
                }
                people.leave(people.find(ids.get(0)).orElseThrow().entityId(), NpcView.Presence.DECEASED, 40);
                fail[0] = true;
                try {
                    data.save(path.toFile());
                    h.fail("Unpublished death reported saved");
                } catch (UncheckedIOException expected) {
                    h.assertTrue(data.isDirty() && read(path).equals(active) && read(RegistryFile.backup(path)).equals(active),
                        "Split publication");
                }
                fail[0] = false;
                var finalTag = commit(h, path, data);
                var restored = RegistryData.decode(finalTag);
                h.assertTrue(restored.population().liveGuards() == 1 && restored.registry().orElseThrow()
                    .guardBook().snapshot().pending().isEmpty() && events.size() == 3 && events.get(2).reason() == DEATH,
                    "Death and release did not commit together");
            }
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
