package io.github.villagernations.forge.gametest;

import static io.github.villagernations.forge.persistence.RegistryGameTests.legacy;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import io.github.villagernations.core.domain.Reputation.*;
import io.github.villagernations.forge.VillagerNationsMod;
import io.github.villagernations.forge.persistence.RegistryData;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraftforge.gametest.*;

@GameTestHolder(VillagerNationsMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DiplomacyGameTests {
    private static final String ROOM = "populationgametests.room";
    private static final DiplomacyRules RULES = new DiplomacyRules(1024, 200, 50, 99, 99, 1, 1, 2, 4);
    private static final PlayerId PLAYER = new PlayerId(new UUID(41, 5));

    private DiplomacyGameTests() {}

    private static WorldRuntime open(RegistryData data, long[] tick, List<DiplomaticEvent> events) {
        var runtime = new WorldRuntime(data, () -> tick[0], () -> new UUID(58, 1));
        runtime.configureDiplomacy(() -> RULES, () -> 100, events::add);
        return runtime;
    }

    private static SettlementId village(WorldRuntime r, int index) {
        var key = new ChunkKey("minecraft:overworld", 600000 + index, -600000);
        return r.observe(new VillageSite(key, "minecraft:village_plains", key.chunkX() * 16, 64,
            key.chunkZ() * 16)).orElseThrow().id();
    }

    private static int points(WorldRuntime r, Pair p) {
        return r.queries().reputation(p.player(), p.settlement()).orElseThrow().reputation().points().intValueExact();
    }

    private static void reject(GameTestHelper h, CompoundTag input) {
        var before = input.copy();
        try {
            RegistryData.decode(input);
            h.fail("Invalid diplomacy record accepted");
        } catch (IllegalArgumentException ex) {
            h.assertTrue(before.equals(input), "Invalid input modified");
        }
    }

    @GameTest(template = ROOM)
    public static void unloadedTreatyAndMigration(GameTestHelper h) {
        var source = h.getLevel().getChunkSource();
        int loaded = source.getLoadedChunksCount();
        h.assertTrue(source.getChunkNow(600000, -600000) == null && source.getChunkNow(600004, -600000) == null,
            "Test sites must be unloaded");
        long[] time = {0};
        var history = new ArrayList<DiplomaticEvent>();
        var data = new RegistryData();
        Pair a, b;
        List<NpcView> before;
        List<ChunkKey> land;
        Optional<Personality> traits;
        try (var r = open(data, time, history)) {
            a = new Pair(PLAYER, village(r, 0));
            b = new Pair(PLAYER, village(r, 4));
            for (var pair : List.of(a, b)) {
                for (var form : List.of(NpcView.Form.GUARD, NpcView.Form.IRON_GOLEM, NpcView.Form.VILLAGER)) {
                    var uuid = new UUID(pair == a ? 11 : 12, form.ordinal());
                    r.populationStore().join(uuid, Optional.empty(), Optional.of(pair.settlement()), form).orElseThrow();
                    r.populationStore().leave(uuid, NpcView.Presence.UNLOADED, 0);
                }
            }
            before = r.populationStore().snapshot();
            r.updateTerritories(0, 200, true, k -> Optional.empty(), () -> true);
            land = r.queries().territory(a.settlement());
            traits = r.queries().personality(a.settlement());
            h.assertTrue(!land.isEmpty() && before.size() == 6 && traits.isPresent(), "Incomplete fixture");
            r.record(new Action(new UUID(8, 1), 0, a, Cause.GUARD_KILLED)).orElseThrow();
            r.record(new Action(new UUID(8, 2), 0, new Pair(new PlayerId(new UUID(41, 6)), b.settlement()),
                Cause.CURE)).orElseThrow();
        }
        var v7 = legacy(data);
        v7.putInt("schemaVersion", 7);
        v7.remove("diplomacy");
        v7.getList("reputations", Tag.TAG_COMPOUND).forEach(tag -> ((CompoundTag) tag).remove("remainder"));
        var original = v7.copy();
        var migrated = RegistryData.decode(v7);
        h.assertTrue(migrated.isDirty() && original.equals(v7), "Migration wrote into old data");
        var encoded = migrated.save(new CompoundTag());
        var current = RegistryData.decode(encoded);
        h.assertTrue(!current.isDirty() && encoded.equals(current.save(new CompoundTag())), "Unstable current schema");
        try (var r = open(current, time, history)) {
            h.assertTrue(points(r, a) == -20 && r.queries().allies(a.settlement()).isEmpty(), "Legacy score lost");
            for (int step = 0; step < 100 && !r.diplomacyStats().aligning(); step++) {
                if (r.updateDiplomacy(() -> false) == 0) time[0] += RULES.interval();
            }
            h.assertTrue(r.diplomacyStats().aligning(), "No pending treaty");
            r.record(new Action(new UUID(8, 3), time[0], a, Cause.EMERALD)).orElseThrow();
            h.assertTrue(points(r, a) == -17 && points(r, b) == -2, "Action preceded initial adjustment");
        }
        var currentTag = current.save(new CompoundTag());
        var pending = legacy(current);
        var damaged = pending.copy();
        damaged.getCompound("diplomacy").putLong("unsupported", 1);
        reject(h, damaged);
        damaged = pending.copy();
        damaged.putInt("schemaVersion", 7);
        reject(h, damaged);
        damaged = pending.copy();
        damaged.getCompound("diplomacy").getList("alignments", Tag.TAG_COMPOUND).getCompound(0).putInt("cursor", -1);
        reject(h, damaged);
        // Schema 8 persisted exactly one job whose token was the most recent event.
        var v8 = pending.copy();
        v8.putInt("schemaVersion", 8);
        var graph = v8.getCompound("diplomacy");
        var legacyJob = graph.getList("alignments", Tag.TAG_COMPOUND).getCompound(0);
        legacyJob.remove("sequence");
        graph.put("alignment", legacyJob);
        for (var field : List.of("alignments", "skipped", "alignmentTurn", "retired")) graph.remove(field);
        var preserved = v8.copy();
        var migrated8 = RegistryData.decode(v8);
        h.assertTrue(migrated8.isDirty() && preserved.equals(v8)
            && currentTag.equals(migrated8.save(new CompoundTag())), "Legacy alignment migration lost progress");
        damaged = v8.copy();
        damaged.getCompound("diplomacy").getCompound("alignment").putUUID("token", new UUID(88, 123));
        reject(h, damaged);
        damaged = pending.copy();
        var jobs = damaged.getCompound("diplomacy").getList("alignments", Tag.TAG_COMPOUND);
        jobs.add(jobs.getCompound(0).copy());
        reject(h, damaged);
        var resumed = RegistryData.decode(migrated8.save(new CompoundTag()));
        var second = new Action(new UUID(8, 4), time[0], a, Cause.TRADE);
        try (var r = open(resumed, time, history)) {
            h.assertTrue(r.diplomacyStats().aligning(), "Alignment missing on restart");
            r.updateDiplomacy(() -> true);
            h.assertTrue(!r.diplomacyStats().aligning() && points(r, a) == -17, "Alignment duplicated");
            h.assertTrue(points(r, new Pair(new PlayerId(new UUID(41, 6)), a.settlement())) == 2, "Player skipped");
            r.record(second).orElseThrow();
            h.assertTrue(points(r, b) == -1, "Lost signed remainder");
        }
        var saved = resumed.save(new CompoundTag());
        try (var r = open(RegistryData.decode(saved), time, history)) {
            h.assertTrue(r.record(second).isEmpty() && points(r, a) == -16 && points(r, b) == -1,
                "Replayed shared action after load");
            h.assertTrue(r.queries().allies(b.settlement()).equals(List.of(a.settlement()))
                && r.queries().personality(a.settlement()).equals(traits)
                && r.queries().territory(a.settlement()).equals(land)
                && new HashSet<>(r.populationStore().snapshot()).equals(new HashSet<>(before)), "Identity lost");
            h.assertTrue(r.updateDiplomacy(() -> true) == 0 && history.stream()
                .filter(e -> e.kind() == DiplomaticEvent.Kind.FORMED).count() == 1, "Duplicate notification");
        }
        h.assertTrue(source.getLoadedChunksCount() == loaded && source.getChunkNow(600000, -600000) == null
            && source.getChunkNow(600004, -600000) == null, "Diplomacy touched terrain");
        saved = legacy(resumed);
        damaged = saved.copy();
        damaged.getList("reputations", Tag.TAG_COMPOUND).getCompound(0).putInt("remainder", -100);
        reject(h, damaged);
        for (int i = 0; i < 4; i++) {
            damaged = saved.copy();
            var rows = damaged.getCompound("diplomacy").getList("schedules", Tag.TAG_COMPOUND);
            var row = rows.getCompound(0).getLongArray("edges").length == 0 ? rows.getCompound(1) : rows.getCompound(0);
            long[] edge = row.getLongArray("edges");
            if (i == 0) edge[0] ^= 1L;
            if (i == 1) edge[2] = -1;
            if (i == 2) edge[3] |= 0x4000;
            if (i == 3) rows.add(row.copy());
            reject(h, damaged);
        }
        h.succeed();
    }

    // Real domain elections, with a long direct treaty fixture so its own breakup is not under test.
    static void elect(GameTestHelper h, WorldRuntime r, RegistryData data, long[] tick,
                      List<SettlementId> members, List<FactionEvent> events) {
        var graph = data.registry().orElseThrow().diplomacy();
        var schedules = new HashMap<SettlementId, Diplomacy.Schedule>();
        var ids = members.stream().sorted(Comparator.comparing(SettlementId::value)).toList();
        for (var id : ids) schedules.put(id, graph.schedule(id));
        for (int i = 1; i < ids.size(); i++)
            graph.restoreLink(ids.get(i - 1), ids.get(i), new Diplomacy.Link(90, true, true, 0, Long.MAX_VALUE));
        int links = ids.size() - 1;
        graph.restore(schedules, new Diplomacy.Totals(links * 2, links, 0, links, 0, 0), graph.progress());
        r.configureDiplomacy(() -> RULES, () -> 100, event -> {});
        r.configureFactions(() -> true, () -> 75, events::add);
        for (int i = 0; i < 2000; i++) {
            drain(h, r, false);
            if (r.queries().factionOf(ids.get(0)).map(s -> s.membership().members().size()).orElse(0) == ids.size()) return;
            tick[0] += RULES.interval();
        }
        h.fail("Election stalled");
    }

    @GameTest(template = ROOM)
    public static void factionRestartUnloadedAndDisabled(GameTestHelper h) {
        var source = h.getLevel().getChunkSource();
        long[] tick = {0};
        var events = new ArrayList<FactionEvent>();
        var data = new RegistryData();
        FactionSnapshot state;
        Action submitted;
        try (var r = open(data, tick, new ArrayList<>())) {
            var ids = List.of(village(r, 0), village(r, 2), village(r, 4));
            elect(h, r, data, tick, ids, events);
            state = r.queries().factionOf(ids.get(0)).orElseThrow();
            h.assertTrue(events.stream().filter(e -> e.kind() == FactionEvent.Kind.CREATED).count() == 1
                && events.stream().filter(e -> e.kind() == FactionEvent.Kind.MEMBER_JOINED).count() == 1,
                "Founders or subsequent admission duplicated");
            submitted = new Action(new UUID(92, 0), tick[0], new Pair(PLAYER, ids.get(0)), Cause.GUARD_KILLED);
            r.record(submitted).orElseThrow();
            tick[0] += RULES.interval();
            h.assertTrue(r.updateDiplomacy(() -> false) == 1 && r.factionStats().pending() > 0, "Round not suspended");
        }
        var copy = RegistryData.decode(data.save(new CompoundTag()));
        var resumedEvents = new ArrayList<FactionEvent>();
        try (var r = open(copy, tick, new ArrayList<>())) {
            r.configureFactions(() -> true, () -> 75, resumedEvents::add);
            h.assertTrue(resumedEvents.isEmpty() && r.queries().faction(state.membership().id()).orElseThrow().equals(state),
                "Restart changed membership or replayed an event");
            h.assertTrue(r.record(submitted).isEmpty(), "Repeated action");
            for (var id : state.membership().members()) h.assertTrue(points(r, new Pair(PLAYER, id))
                == (submitted.pair().settlement().equals(id) ? -20 : -15), "Incorrect faction price standing");
            drain(h, r, true);
        }
        var expected = new ArrayList<FactionEvent>();
        try (var r = open(data, tick, new ArrayList<>())) {
            r.configureFactions(() -> true, () -> 75, expected::add);
            drain(h, r, false);
        }
        h.assertTrue(resumedEvents.equals(expected) && data.save(new CompoundTag()).equals(copy.save(new CompoundTag())),
            "Resumed state diverged");
        try (var r = open(copy, tick, new ArrayList<>())) {
            r.configureFactions(() -> false, () -> 75, expected::add);
            tick[0] += 100 * RULES.interval();
            drain(h, r, false);
            h.assertTrue(r.queries().faction(state.membership().id()).orElseThrow().equals(state), "Disabled state erased");
            r.configureFactions(() -> true, () -> 75, expected::add);
            h.assertTrue(r.factionStats().due() == tick[0] + RULES.interval(), "Backlog on re-enable");
        }
        h.assertTrue(source.getChunkNow(600000, -600000) == null && source.getChunkNow(600004, -600000) == null,
            "Faction loaded chunks");
        h.succeed();
    }

    private static void drain(GameTestHelper h, WorldRuntime r, boolean single) {
        for (int step = 0; step < 5000; step++) {
            if (r.updateDiplomacy(() -> !single) == 0) return;
        }
        h.fail("Diplomacy did not finish");
    }

    @GameTest(template = ROOM)
    public static void overlappingJobsAndRetirementCheckpoint(GameTestHelper h) {
        var data = new RegistryData();
        long[] time = {0};
        var history = new ArrayList<DiplomaticEvent>();
        var ids = new ArrayList<SettlementId>();
        try (var r = open(data, time, history)) {
            var registry = data.registry().orElseThrow();
            for (int i = 0; i < 4; i++) {
                var chunk = new ChunkKey("minecraft:overworld", i, 0);
                var site = new VillageSite(chunk, "villagernations:bell", i * 16, 64, 0);
                ids.add(registry.register(site, 0, SettlementDetails.Origin.ARTIFICIAL).orElseThrow().id());
            }
            ids.sort(Comparator.comparing(SettlementId::value));
            var pop = r.populationStore();
            for (int i = 0; i < 3; i++) pop.join(new UUID(3, i), Optional.empty(), Optional.of(ids.get(0))).orElseThrow();
            pop.trackFromFounding(ids.get(0));
            for (int i = 0; i < 100; i++) {
                var pair = new Pair(new PlayerId(new UUID(55, i)), ids.get(0));
                r.record(new Action(new UUID(99, i), 0, pair, Cause.GUARD_KILLED)).orElseThrow();
            }
            drain(h, r, true);
            time[0] = 200;
            r.updateDiplomacy(() -> true);
            h.assertTrue(r.diplomacyStats().alignments() > 1, "Missing overlapping alignments");
            var during = new Action(new UUID(21, 33), time[0],
                new Pair(new PlayerId(new UUID(55, 99)), ids.get(2)), Cause.CURE);
            r.record(during).orElseThrow();
            for (int i = 0; i < 3; i++) pop.leave(new UUID(3, i), NpcView.Presence.DECEASED, time[0]);
        }
        var copy = RegistryData.decode(data.save(new CompoundTag()));
        var expected = new ArrayList<DiplomaticEvent>();
        time[0] += 100;
        try (var r = open(data, time, expected)) {
            drain(h, r, false);
        }
        var actual = new ArrayList<DiplomaticEvent>();
        try (var r = open(copy, time, actual)) {
            r.updateDiplomacy(() -> false);
            h.assertTrue(r.diplomacyStats().retired() == 1 && r.diplomacyStats().aligning(),
                "Destroyed center still scheduled");
        }
        var restarted = RegistryData.decode(copy.save(new CompoundTag()));
        try (var r = open(restarted, time, actual)) {
            drain(h, r, true);
            h.assertTrue(r.diplomacyStats().queued() == 3 && r.queries().allies(ids.get(0)).isEmpty(),
                "Reactivated archive");
            h.assertTrue(!actual.isEmpty() && expected.equals(actual), "Unexpected breakup sequence");
        }
        var end = restarted.save(new CompoundTag());
        h.assertTrue(end.equals(data.save(new CompoundTag())), "Restored ledger, graph or schedule diverged");
        var again = RegistryData.decode(end);
        try (var r = open(again, time, actual)) {
            h.assertTrue(r.updateDiplomacy(() -> true) == 0 && expected.equals(actual), "Replayed retirement");
            var old = new Pair(PLAYER, ids.get(0));
            r.record(new Action(new UUID(21, 5), time[0], new Pair(PLAYER, ids.get(1)), Cause.CURE)).orElseThrow();
            h.assertTrue(points(r, old) == 0, "Shared into an archive");
        }
        h.succeed();
    }

    @GameTest(template = ROOM)
    public static void discoveryCheckpoint(GameTestHelper h) {
        var data = new RegistryData();
        long[] tick = {0};
        var events = new ArrayList<DiplomaticEvent>();
        try (var r = open(data, tick, events)) {
            for (int i = 0; i < 35; i++) village(r, i);
            h.assertTrue(r.updateDiplomacy(() -> false) == 1 && !events.isEmpty() && events.size() <= 16,
                "Contact scan ignored time slice");
        }
        var checkpoint = data.save(new CompoundTag());
        var copy = RegistryData.decode(checkpoint);
        try (var r = open(copy, tick, events)) {
            for (int i = 0; i < 200 && r.updateDiplomacy(() -> false) != 0; i++) {}
            h.assertTrue(r.diplomacyStats().next() == 200 && r.diplomacyStats().queued() == 35
                && events.size() == 595 && events.stream().map(DiplomaticEvent::eventId).distinct().count() == 595,
                "Partial scan duplicated or lost contacts");
        }
        try (var uninterrupted = open(data, tick, new ArrayList<>())) {
            for (int i = 0; i < 10 && uninterrupted.updateDiplomacy(() -> true) != 0; i++) {}
        }
        h.assertTrue(copy.save(new CompoundTag()).equals(data.save(new CompoundTag())), "Divergent resumed scan");
        h.succeed();
    }
}
