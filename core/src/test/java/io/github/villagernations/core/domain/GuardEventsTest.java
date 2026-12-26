package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.GuardBook.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static io.github.villagernations.core.domain.GuardEvents.Result.*;
import static io.github.villagernations.api.model.NpcView.*;
import static org.junit.jupiter.api.Assertions.*;

class GuardEventsTest {
    private static final UUID WORLD = new UUID(6, 11);
    private static final SettlementId HOME = new SettlementId(new UUID(0, 1));
    private static final SettlementId ALLY = new SettlementId(new UUID(0, 2));
    private static final SettlementId OTHER = new SettlementId(new UUID(0, 3));
    private static final PlayerId PLAYER = new PlayerId(new UUID(1, 4));

    private static SettlementView site(SettlementId id, String dimension, int x) {
        return new SettlementView(id, "Home" + x, Optional.of(new SettlementDetails(
            new ChunkKey(dimension, x, 0), "test:village", x * 16, 64, 0, x, 0, x)));
    }

    private static final class Fixture implements GuardEvents.Witness {
        final SettlementRegistry registry;
        final Population pop;
        final GuardEvents service;
        final List<GuardEvents.Transition> events = new ArrayList<>();
        final Set<NpcId> missing = new HashSet<>();
        final Set<SettlementId> destroyed = new HashSet<>();
        long tick = 5;
        int writes;
        boolean enabled = true;
        boolean online = true;

        Fixture() { this(WORLD, false); }
        Fixture(UUID world, boolean reverse) {
            var sites = new ArrayList<>(List.of(site(HOME, "minecraft:overworld", 0),
                site(ALLY, "minecraft:overworld", 1), site(OTHER, "minecraft:the_nether", 2)));
            if (reverse) Collections.reverse(sites);
            registry = new SettlementRegistry(new WorldSnapshot(world, 0, sites));
            pop = new Population(world, id -> registry.find(id).isPresent(), () -> {});
            service = new GuardEvents(registry, pop, id -> !destroyed.contains(id), () -> tick, () -> enabled,
                () -> 100, this, () -> writes++, e -> {
                    assertEquals(writes, e.sequence(), "Transition before dirty tracking");
                    assertEquals(e.sequence(), registry.guardBook().sequence);
                    events.add(e);
                });
        }

        public boolean present(NpcView row, String dimension) { return !missing.contains(row.id()); }
        public boolean online(PlayerId player, String dimension) { return online; }

        NpcId add(int n, SettlementId owner, Form form) {
            var id = pop.join(new UUID(15, n), Optional.empty(), Optional.of(owner), form).orElseThrow().id();
            if (form == Form.GUARD) service.confirm(id);
            return id;
        }
        List<NpcId> group(int count) {
            var ids = new ArrayList<NpcId>();
            for (int i = 0; i < count; i++) ids.add(add(i, HOME, Form.GUARD));
            return ids;
        }
        Request request(List<NpcId> ids) {
            return new Request(service.nextKey(), HOME, ids, false, Optional.empty(), tick + 100);
        }
        Request aid(List<NpcId> ids) {
            return new Request(service.nextKey(), HOME, ids, true, Optional.empty(), tick + 20000);
        }
        void leave(NpcId id, Presence reason) { pop.leave(pop.find(id).orElseThrow().entityId(), reason, tick); }
        void link() {
            var graph = registry.diplomacy();
            graph.restoreLink(HOME, ALLY, new Diplomacy.Link(-40, true, true, 0, 0));
            graph.restore(Map.of(HOME, graph.schedule(HOME), ALLY, graph.schedule(ALLY), OTHER, graph.schedule(OTHER)),
                new Diplomacy.Totals(2, 1, 1, 1, 0, 0), new Diplomacy.Progress(List.of(), false, 0, Set.of()));
        }
    }

    @Test void allOrNothingEvenAtTheLastWitness() {
        var f = new Fixture();
        var ids = f.group(6);
        for (var rejected : List.of(ids.subList(0, 1), ids, List.of(ids.get(1), ids.get(1))))
            assertEquals(INVALID_GROUP, f.service.reserve(f.request(rejected)));
        var five = f.request(ids.subList(0, 5));
        f.missing.add(five.guards().get(4));
        assertEquals(ABSENT, f.service.reserve(five));
        assertEquals(0, f.writes);
        assertEquals(0, f.service.stats().assigned());
        f.missing.clear();
        assertEquals(RESERVED, f.service.reserve(five));
        assertEquals(1, f.service.stats().available());
        assertEquals(6, f.pop.census(HOME).total());
        assertEquals(WRONG_PHASE, f.service.finish(five.key()));
        assertEquals(STARTED, f.service.start(five.key()));
        assertEquals(COMPLETED, f.service.finish(five.key()));
        assertEquals(6, f.service.stats().available());
    }

    @Test void rejectsWrongFormWorldTimeAndDimension() {
        var f = new Fixture();
        var guard = f.group(1).get(0);
        for (var form : List.of(Form.VILLAGER, Form.IRON_GOLEM, Form.ZOMBIE_VILLAGER))
            assertEquals(UNAVAILABLE, f.service.reserve(f.request(List.of(guard, f.add(10 + form.ordinal(), HOME, form)))));
        var far = f.add(20, OTHER, Form.GUARD);
        assertEquals(WRONG_DIMENSION, f.service.reserve(f.aid(List.of(guard, far))));
        var ids = List.of(guard, far);
        assertEquals(WRONG_WORLD, f.service.reserve(new Request(new Key(new UUID(2, 1), 1), HOME,
            ids, true, Optional.empty(), 40)));
        for (long deadline : new long[]{f.tick, -1, f.tick + GuardBook.MAX_TICKS + 1})
            assertEquals(INVALID_TIME, f.service.reserve(new Request(f.service.nextKey(), HOME, ids, true,
                Optional.empty(), deadline)));
        assertEquals(0, f.writes);
    }

    @Test void synchronousCompetitionReplayAndStaleRelease() {
        var f = new Fixture();
        var ids = f.group(3);
        var a = f.request(ids.subList(0, 2));
        var changed = f.request(ids.subList(1, 3));
        assertEquals(RESERVED, f.service.reserve(a));
        assertEquals(REPLAY, f.service.reserve(new Request(a.key(), HOME, List.of(ids.get(1), ids.get(0)), false,
            Optional.empty(), a.deadline())));
        assertEquals(CHANGED, f.service.reserve(changed));
        var b = f.request(ids.subList(1, 3));
        assertEquals(BUSY, f.service.reserve(b));
        assertTrue(f.service.available(ids.get(2)));
        assertEquals(STARTED, f.service.start(a.key()));
        assertEquals(REPLAY, f.service.start(a.key()));
        assertEquals(CANCELLED, f.service.cancel(a.key()));
        assertEquals(RESERVED, f.service.reserve(b));
        assertEquals(STALE, f.service.cancel(a.key()));
        assertEquals(STALE, f.service.reserve(a));
        assertEquals(2, f.service.stats().assigned());
        assertEquals(4, f.events.size());
    }

    @Test void registryBehindOrAheadOfTheOriginal() {
        var f = new Fixture();
        var ids = f.group(3);
        var a = f.request(ids.subList(0, 2));
        f.service.reserve(a);
        f.missing.add(ids.get(1));
        assertEquals(ABSENT, f.service.start(a.key()));
        assertEquals(2, f.service.stats().available());
        assertEquals(0, f.service.stats().assigned());
        f.missing.clear();
        f.service.confirm(ids.get(1));
        f.service.conflict(ids.get(0));
        assertEquals(CONFLICT, f.service.reserve(f.request(ids.subList(0, 2))));
        f.service.confirm(ids.get(0));
        var b = f.request(ids.subList(0, 2));
        assertEquals(RESERVED, f.service.reserve(b));
        f.leave(ids.get(1), Presence.UNKNOWN);
        assertEquals(Presence.UNKNOWN, f.pop.find(ids.get(1)).orElseThrow().presence());
        assertEquals(3, f.service.stats().live());
        assertEquals(1, f.service.stats().waiting());
        assertEquals(0, f.service.stats().conflicts());
        assertEquals(0, f.service.stats().assigned());
        assertEquals(2, f.service.stats().available());
    }

    @Test void conversionUsesLogicalIdentityAndReleasesSurvivors() {
        var f = new Fixture();
        var a = f.add(30, HOME, Form.VILLAGER);
        var old = f.pop.find(a).orElseThrow().entityId();
        var replacement = new UUID(14, 8);
        assertEquals(a, f.pop.convert(old, replacement, Form.GUARD).orElseThrow().id());
        f.service.confirm(a);
        var b = f.add(40, HOME, Form.GUARD);
        var request = f.request(List.of(a, b));
        assertEquals(RESERVED, f.service.reserve(request));
        f.pop.convert(replacement, new UUID(14, 9), Form.ZOMBIE_VILLAGER).orElseThrow();
        f.pop.leave(replacement, Presence.DECEASED, f.tick);
        assertTrue(f.service.available(b));
        assertEquals(1, f.pop.census(HOME).guards());
        assertEquals(2, f.pop.census(HOME).total());
        assertEquals(2, f.events.size());
    }

    @Test void aidNeedsConsentAndLiveTreatyAtActivation() {
        var f = new Fixture();
        var ids = List.of(f.add(1, HOME, Form.GUARD), f.add(2, ALLY, Form.GUARD));
        assertEquals(NO_ALLIANCE, f.service.reserve(f.aid(ids)));
        f.link();
        assertEquals(NO_ALLIANCE, f.service.reserve(f.request(ids)));
        var request = f.aid(ids);
        assertEquals(RESERVED, f.service.reserve(request));
        var d = f.registry.diplomacy();
        var rule = new DiplomacyRules(1024, 200, 50, 1, 1, 99, 1, 2, 4);
        for (int i = 0; i < 50 && !d.allies(HOME, id -> true).isEmpty(); i++) {
            f.tick = Math.max(f.tick, d.diagnostics().next());
            d.tick(f.tick, rule, f.pop, 24000, id -> true, e -> {}, p -> {}, () -> true);
        }
        assertTrue(d.allies(HOME, id -> true).isEmpty());
        assertEquals(NO_ALLIANCE, f.service.start(request.key()));
        assertEquals(2, f.service.stats().available());
        assertEquals(1, f.pop.census(HOME).total());
        assertEquals(1, f.pop.census(ALLY).total());
        assertEquals(ALLY, f.pop.find(ids.get(1)).orElseThrow().settlement().orElseThrow());
    }

    @Test void membershipDoesNotAuthorizeAidAndCapitalDoesNotOwnGuards() {
        var f = new Fixture();
        var ids = List.of(f.add(1, HOME, Form.GUARD), f.add(2, ALLY, Form.GUARD));
        var countries = f.registry.diplomacy().factions();
        var group = new FactionService.State(new PoliticalSide(true, new UUID(4, 1)), "G", 4, 0, HOME);
        countries.states.put(group.side, group);
        countries.attach(group, HOME);
        countries.attach(group, ALLY);
        var request = f.aid(ids);
        assertEquals(NO_ALLIANCE, f.service.reserve(request));
        f.link();
        assertEquals(RESERVED, f.service.reserve(request));
        group.capital = ALLY;
        assertEquals(STARTED, f.service.start(request.key()));
        assertEquals(HOME, f.pop.find(ids.get(0)).orElseThrow().settlement().orElseThrow());
        assertEquals(2, countries.snapshot(new FactionId(group.side.id()), f.pop).orElseThrow().population());
        f.destroyed.add(HOME);
        f.tick += 20;
        assertEquals(1, f.service.tick(() -> true));
        assertEquals(DESTROYED, f.events.get(2).reason());
        assertEquals(0, f.service.stats().assigned());
    }

    @Test void confirmedDeathAndDuplicateNotificationAreIrreversible() {
        var f = new Fixture();
        var ids = f.group(3);
        var a = f.request(ids.subList(0, 2));
        f.service.reserve(a);
        f.service.start(a.key());
        f.leave(ids.get(0), Presence.DECEASED);
        f.leave(ids.get(0), Presence.DECEASED);
        var row = f.pop.find(ids.get(0)).orElseThrow();
        assertTrue(f.pop.join(row.entityId(), Optional.of(row.id()), row.settlement(), Form.GUARD).isEmpty());
        assertEquals(2, f.service.stats().live());
        assertEquals(2, f.service.stats().available());
        assertEquals(3, f.events.size());
        assertEquals(DEATH, f.events.get(2).reason());
    }

    @Test void logoutAndDimensionLossCannotWeakenPause() {
        var f = new Fixture();
        var ids = f.group(2);
        var a = new Request(f.service.nextKey(), HOME, ids, false, Optional.of(PLAYER), 900);
        f.service.reserve(a);
        f.service.disconnected(PLAYER);
        f.service.disconnected(PLAYER);
        var next = new Request(f.service.nextKey(), HOME, ids, false, Optional.of(PLAYER), 900);
        assertEquals(PAUSED, f.service.reserve(next));
        f.tick += 100;
        assertEquals(RESERVED, f.service.reserve(next));
        f.online = false;
        assertEquals(TARGET_LEFT, f.service.start(next.key()));
        assertEquals(2, f.service.stats().available());
    }

    @Test void identicalLogicalIdsNeverCrossWorldBoundaries() {
        var a = new Fixture();
        var b = new Fixture();
        var first = a.request(a.group(2));
        var second = b.request(b.group(2));
        assertEquals(first, second);
        a.service.reserve(first);
        assertEquals(2, b.service.stats().available());
        b.service.reserve(second);
        a.service.stopping();
        assertEquals(0, a.service.stats().assigned());
        assertEquals(2, b.service.stats().assigned());
        a.service.close();
        assertThrows(IllegalStateException.class, a.service::stats);
    }

    private static List<Long> expire(int budget, boolean reverse) {
        var f = new Fixture(WORLD, reverse);
        var ids = new ArrayList<NpcId>();
        for (int i = 0; i < 200; i++) ids.add(f.add(reverse ? 199 - i : i, HOME, Form.GUARD));
        if (reverse) Collections.reverse(ids);
        for (int i = 0; i < 200; i += 2)
            assertEquals(RESERVED, f.service.reserve(f.request(ids.subList(i, i + 2))));
        f.tick += 100;
        while (f.service.stats().assigned() > 0) {
            long start = f.writes;
            int ops = f.service.tick(() -> f.writes - start < budget);
            assertTrue(ops > 0 && ops <= Math.min(16, budget));
            f.tick++;
        }
        assertEquals(100, f.service.stats().expired());
        assertEquals(200, f.service.stats().available());
        assertEquals((100 - 1) / Math.min(16, budget), f.service.stats().maxDelay());
        return f.events.stream().filter(e -> e.reason() == EXPIRED).map(e -> e.request().key().number()).toList();
    }

    @Test void simultaneousDeadlinesAndReverseRegistrationPreserveOrder() {
        assertEquals(expire(1, false), expire(8, true));
        assertEquals(expire(8, true), expire(32, false));
    }

    @Test void deferredTickStillCapturesBriefDisableAndImmediateAbsence() {
        var f = new Fixture();
        var ids = f.group(4);
        for (int i = 0; i < 4; i += 2)
            assertEquals(RESERVED, f.service.reserve(f.request(ids.subList(i, i + 2))));
        f.enabled = false;
        assertEquals(0, f.service.tick(() -> true, true));
        f.enabled = true;
        f.leave(ids.get(0), Presence.UNLOADED);
        assertEquals(2, f.service.stats().assigned());
        assertTrue(f.service.available(ids.get(1)));
        assertEquals(1, f.service.tick(() -> false));
        assertEquals(0, f.service.stats().assigned());
        assertEquals(3, f.service.stats().available());
        assertEquals(List.of(RESERVED, RESERVED, ABSENT, DISABLED),
            f.events.stream().map(GuardEvents.Transition::reason).toList());
    }

    @Test void disabledClosesTheWholeOldQueueAcrossSlices() {
        var f = new Fixture();
        var ids = f.group(40);
        for (int i = 0; i < 40; i += 2) f.service.reserve(f.request(ids.subList(i, i + 2)));
        f.enabled = false;
        assertEquals(16, f.service.tick(() -> true));
        f.enabled = true;
        assertEquals(4, f.service.tick(() -> true));
        assertEquals(40, f.service.stats().available());
        assertEquals(20, f.events.stream().filter(e -> e.reason() == DISABLED).count());
    }
}
