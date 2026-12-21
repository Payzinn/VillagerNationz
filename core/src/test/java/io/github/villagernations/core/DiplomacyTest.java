package io.github.villagernations.core;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.DiplomaticRelationView.Status;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import io.github.villagernations.core.domain.Reputation.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class DiplomacyTest {
    private static final PlayerId P = new PlayerId(new UUID(20, 1));
    private static final PlayerId Q = new PlayerId(new UUID(20, 2));
    private static final DiplomacyRules FAST = new DiplomacyRules(1024, 200, 50, 99, 99, 99, 99, 2, 2);

    private static final class World implements AutoCloseable {
        final InMemoryWorldRepository store = new InMemoryWorldRepository();
        final List<DiplomaticEvent> history = new ArrayList<>();
        final WorldRuntime r;
        final List<SettlementId> ids = new ArrayList<>();
        final DiplomacyRules rules;
        long tick, serial;

        World(long seed, DiplomacyRules rules, int... positions) {
            this.rules = rules;
            r = new WorldRuntime(store, () -> tick, () -> new UUID(seed, 1));
            r.configureDiplomacy(() -> rules, () -> 100, history::add);
            for (int x : positions) {
                var chunk = new ChunkKey("minecraft:overworld", x >> 4, 0);
                ids.add(r.observe(new VillageSite(chunk, "minecraft:village_plains", x, 64, 0)).orElseThrow().id());
            }
            ids.sort(Comparator.comparing(SettlementId::value));
        }

        SettlementRegistry registry() { return store.registry().orElseThrow(); }

        void drain(boolean single) {
            int steps = 0;
            int n;
            do {
                n = r.updateDiplomacy(() -> !single);
                assertTrue(n <= (single ? 1 : Diplomacy.BATCH));
                if (++steps > 200000) fail("Stalled queue");
            } while (n > 0);
            assertTrue(r.diplomacyStats().next() > tick);
            long active = ids.stream().filter(id -> r.queries().population(id).orElseThrow()
                .status(tick, 100) != PopulationView.Status.DESTROYED).count();
            assertEquals(active, r.diplomacyStats().queued());
        }

        void cycle() { tick += rules.interval(); drain(false); }

        void treaty(int a, int b) {
            registry().diplomacy().restoreLink(ids.get(a), ids.get(b), new Diplomacy.Link(35, true, true, 0, 0));
        }

        Action act(int i, PlayerId player, Cause cause) {
            var action = new Action(new UUID(7, ++serial), tick, new Pair(player, ids.get(i)), cause);
            assertTrue(r.record(action).isPresent());
            return action;
        }

        int score(int i, PlayerId player) {
            return r.queries().reputation(player, ids.get(i)).orElseThrow().reputation().points().intValueExact();
        }

        Status status(int a, int b) {
            return r.queries().relation(ids.get(a), ids.get(b)).orElseThrow().status();
        }

        public void close() { r.close(); }
    }

    @Test void boundaryAndUnknownAreNotEdges() {
        try (var w = new World(1, FAST, -1024, 0, 1025)) {
            w.drain(false);
            assertEquals(1, w.r.diplomacyStats().totals().contacts());
            assertEquals(1, w.history.size());
            var event = w.history.get(0);
            var api = w.r.queries();
            var relation = api.relation(event.first(), event.second());
            assertEquals(Status.NEUTRAL, relation.orElseThrow().status());
            assertEquals(relation, api.relation(event.second(), event.first()));
            assertThrows(IllegalArgumentException.class, () -> api.relation(event.first(), event.first()));
            assertTrue(api.relation(event.first(), new SettlementId(new UUID(3, 5))).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> w.registry().diplomacy()
                .restoreLink(event.first(), event.second(), new Diplomacy.Link(0, false, false, 0, 0)));
            assertThrows(IllegalArgumentException.class, () -> new Diplomacy.Link(101, false, false, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new Diplomacy.Link(-101, false, false, 0, 0));
        }
    }

    @Test void missionRequiresAnExistingVillagerAndNeverCreatesOne() {
        try (var w = new World(5, FAST, 0, 1200)) {
            var home = w.ids.get(0);
            var pop = w.r.populationStore();
            pop.join(new UUID(0, 1), Optional.empty(), Optional.of(home), NpcView.Form.GUARD);
            w.drain(false);
            for (int i = 0; i < 10; i++) w.cycle();
            assertEquals(Status.UNKNOWN, w.status(0, 1));
            var actor = new UUID(0, 2);
            var id = pop.join(actor, Optional.empty(), Optional.of(home)).orElseThrow().id();
            pop.leave(actor, NpcView.Presence.UNLOADED, w.tick);
            var before = pop.snapshot();
            for (int i = 0; i < 20 && w.history.isEmpty(); i++) w.cycle();
            assertEquals(Optional.of(id), w.history.get(0).envoy());
            assertEquals(before, pop.snapshot());
            assertEquals(1, w.r.diplomacyStats().totals().contacts());
        }
    }

    @Test void deterministicWithReversedRegistrationAndDifferentTickBudgets() {
        int[] positions = java.util.stream.IntStream.range(0, 35).map(i -> (i - 17) * 24).toArray();
        int[] reverse = java.util.stream.IntStream.range(0, positions.length).map(i -> positions[34 - i]).toArray();
        try (var a = new World(888, FAST, positions); var b = new World(888, FAST, reverse)) {
            for (int i = 0; i <= 30; i++) {
                a.tick = b.tick = (long) i * FAST.interval();
                a.drain(false);
                b.drain(true);
            }
            assertEquals(a.r.diplomacyStats(), b.r.diplomacyStats());
            assertEquals(a.ids, b.ids);
            for (var id : a.ids) {
                assertEquals(a.r.queries().allies(id), b.r.queries().allies(id));
                for (var peer : b.ids) if (!id.equals(peer)) {
                    assertEquals(a.r.queries().relation(id, peer), b.r.queries().relation(id, peer));
                }
            }
            assertEquals(a.history.stream().map(DiplomaticEvent::eventId).toList(),
                b.history.stream().map(DiplomaticEvent::eventId).toList());
            assertEquals(a.history.stream().map(DiplomaticEvent::kind).toList(),
                b.history.stream().map(DiplomaticEvent::kind).toList());
            assertEquals(a.history.size(), a.history.stream().map(DiplomaticEvent::eventId).distinct().count());
            assertTrue(a.history.stream().noneMatch(e -> e.kind() == DiplomaticEvent.Kind.STATUS && e.before() == e.after()));
        }
    }

    @Test void movingTheClockBetweenSlicesDoesNotShiftThePoliticalPhase() {
        int[] positions = java.util.stream.IntStream.range(0, 12).map(i -> i * 64).toArray();
        try (var a = new World(123, FAST, positions); var b = new World(123, FAST, positions)) {
            for (int i = 0; i <= 25; i++) {
                long due = (long) i * FAST.interval();
                a.tick = b.tick = due;
                a.drain(false);
                while (b.r.updateDiplomacy(() -> false) > 0) {
                    assertTrue(++b.tick < due + FAST.interval(), "Overloaded fixture");
                }
                assertEquals(a.r.diplomacyStats(), b.r.diplomacyStats());
                assertEquals(a.history, b.history);
            }
        }
    }

    @Test void radiusChangesAndNewCentersRefreshOnlyLocalContacts() {
        try (var w = new World(19, FAST, 0, 1200)) {
            w.drain(false);
            assertEquals(Status.UNKNOWN, w.status(0, 1));
            var wider = new DiplomacyRules(1200, 200, 50, 25, 45, 6, 50, 2, 4);
            w.r.configureDiplomacy(() -> wider, () -> 100, w.history::add);
            w.cycle();
            assertEquals(Status.NEUTRAL, w.status(0, 1));
            var far = new ChunkKey("minecraft:overworld", 150, 0);
            w.ids.add(w.r.observe(new VillageSite(far, "minecraft:village_plains", 2400, 64, 0)).orElseThrow().id());
            w.drain(true);
            assertEquals(2, w.r.diplomacyStats().totals().contacts());
            assertEquals(2, w.history.size());
        }
    }

    @Test void traitsAndDecisionsUseOnlyTheirInputs() {
        for (long seed : new long[]{0, -82, 51819, Long.MIN_VALUE, Long.MAX_VALUE}) {
            var p = Politics.traits(seed);
            assertEquals(p, Politics.traits(seed));
            assertEquals(Math.floorMod(seed, 101), p.expansionism());
        }
        var p = new Personality(10, 95, 10, 85, 10, 50, 20, 15);
        var calm = new Politics.Context(p, p, 16, true, false, 50, false, 0, false);
        var danger = new Politics.Context(p, p, 16, true, true, 50, false, 0, false);
        var rules = DiplomacyRules.DEFAULT;
        assertEquals(50, rules.transferPercent(OptionalInt.empty()));
        assertEquals(75, rules.transferPercent(OptionalInt.of(75)));
        assertTrue(Politics.odds(calm, rules, true).propose() < Politics.odds(danger, rules, true).propose());
        for (var context : List.of(calm, danger)) {
            var results = EnumSet.noneOf(Politics.Result.class);
            for (long seed = 0; seed < 10000; seed++) {
                var next = Politics.decide(context, rules, seed, true, true);
                assertEquals(next, Politics.decide(context, rules, seed, true, true));
                results.add(next.result());
                assertEquals(Politics.Result.NONE, Politics.decide(context, rules, seed, false, true).result());
            }
            assertTrue(results.containsAll(List.of(Politics.Result.FORMED, Politics.Result.REFUSED, Politics.Result.NONE)));
        }
        assertEquals(Status.HOSTILE, Politics.status(-60, false));
        assertEquals(Status.RIVAL, Politics.status(-20, false));
        assertEquals(Status.NEUTRAL, Politics.status(24, false));
        assertEquals(Status.FRIENDLY, Politics.status(25, false));
        assertEquals(Status.ALLIED, Politics.status(-100, true));
    }

    @Test void chainAndTriangleNeverRelayOrDoubleCharge() {
        for (boolean triangle : new boolean[]{true, false}) {
            try (var w = new World(82, FAST, 16, 32, 48); var other = new World(43, FAST, 16, 32, 48)) {
                w.treaty(0, 1);
                w.treaty(1, 2);
                if (triangle) w.treaty(0, 2);
                var loss = w.act(0, P, Cause.GUARD_KILLED);
                assertTrue(w.r.record(loss).isEmpty());
                assertEquals(-20, w.score(0, P));
                assertEquals(-10, w.score(1, P));
                assertEquals(triangle ? -10 : 0, w.score(2, P));
                assertEquals(0, w.score(1, Q));
                assertEquals(0, other.score(1, P));
                assertTrue(other.r.queries().allies(other.ids.get(0)).isEmpty());
                assertThrows(UnsupportedOperationException.class, () -> w.r.queries().allies(w.ids.get(1)).clear());
                w.act(0, Q, Cause.EMERALD);
                assertEquals(0, w.score(1, Q));
                w.act(0, Q, Cause.TRADE);
                assertEquals(1, w.score(1, Q));
                w.act(1, Q, Cause.EMERALD_BLOCK);
                assertEquals(6, w.score(1, Q));
                assertEquals(4, w.score(0, Q));
                assertTrue(w.r.record(new Action(new UUID(1, 11), 0, new Pair(Q, w.ids.get(0)), Cause.EMERALD_BLOCK)).isEmpty());
                w.tick++;
                assertTrue(w.r.record(loss).isEmpty());
            }
        }
    }

    @Test void cooldownAndConvergenceAreNotResetByReforming() {
        try (var w = new World(58, FAST, 0, 64)) {
            w.act(0, P, Cause.GUARD_KILLED);
            w.drain(false);
            for (int i = 0; i < 30 && w.status(0, 1) != Status.ALLIED; i++) w.cycle();
            assertEquals(Status.ALLIED, w.status(0, 1));
            assertEquals(-18, w.score(0, P));
            assertEquals(-2, w.score(1, P));
            w.cycle();
            assertEquals(Status.ALLIED, w.status(0, 1));
            for (int i = 0; i < 30 && w.status(0, 1) == Status.ALLIED; i++) w.cycle();
            assertNotEquals(Status.ALLIED, w.status(0, 1));
            w.act(0, P, Cause.GUARD_KILLED);
            assertEquals(-2, w.score(1, P));
            for (int i = 0; i < 200 && w.status(0, 1) != Status.ALLIED; i++) w.cycle();
            assertEquals(Status.ALLIED, w.status(0, 1));
            assertEquals(-38, w.score(0, P));
            assertEquals(-2, w.score(1, P));
            assertTrue(w.r.diplomacyStats().totals().broken() > 0);
        }
    }

    @Test void refusingBlocksImmediateReproposals() {
        var policy = new DiplomacyRules(1024, 200, 50, 99, 1, 1, 95, 4, 2);
        try (var w = new World(14, policy, 0, 32)) {
            w.drain(false);
            for (int i = 0; i < 60 && w.r.diplomacyStats().totals().refused() == 0; i++) w.cycle();
            assertEquals(1, w.r.diplomacyStats().totals().refused());
            for (int i = 0; i < 4; i++) w.cycle();
            assertEquals(1, w.r.diplomacyStats().totals().refused());
            assertNotEquals(Status.ALLIED, w.status(0, 1));
        }
    }

    @Test void confirmedDestructionStopsSharingButIncompleteCensusDoesNot() {
        try (var w = new World(1, FAST, 0, 128)) {
            var pop = w.r.populationStore();
            var home = w.ids.get(0);
            for (int i = 0; i < 3; i++) pop.join(new UUID(2, i), Optional.empty(), Optional.of(home));
            pop.trackFromFounding(home);
            w.drain(false);
            for (int i = 0; i < 25 && w.status(0, 1) != Status.ALLIED; i++) w.cycle();
            assertEquals(Status.ALLIED, w.status(0, 1));
            assertEquals(PopulationView.Status.INCOMPLETE, pop.census(w.ids.get(1)).status(w.tick, 100));
            for (int i = 0; i < 3; i++) pop.leave(new UUID(2, i), NpcView.Presence.DECEASED, w.tick);
            w.tick += 100;
            assertTrue(w.r.queries().allies(w.ids.get(1)).isEmpty());
            w.act(1, P, Cause.CURE);
            assertEquals(0, w.score(0, P));
            long decisions = w.r.diplomacyStats().totals().decisions();
            w.cycle();
            assertEquals(decisions, w.r.diplomacyStats().totals().decisions());
            assertEquals(1, w.r.diplomacyStats().totals().broken());
            assertEquals(1, w.r.diplomacyStats().queued());
        }
    }


    @Test void independentPoliticsAdvancesDuringLongAlignment() {
        try (var w = new World(58, FAST, 0, 64, 128, 192)) {
            for (int i = 0; i < 10000; i++) w.act(0, new PlayerId(new UUID(100, i)), Cause.GUARD_KILLED);
            w.drain(false);
            w.tick = FAST.interval();
            for (int step = 0; step < 32; step++) w.r.updateDiplomacy(() -> false);
            assertTrue(w.r.diplomacyStats().aligning());
            assertEquals(6, w.r.diplomacyStats().totals().decisions());
            assertTrue(w.r.nextDiplomacy(w.ids.get(2)) > w.tick);
        }
    }

    @Test void alignmentFinishesEvenWithNewPlayersWhileItRuns() {
        try (var w = new World(58, FAST, 0, 64)) {
            w.act(0, P, Cause.GUARD_KILLED);
            w.act(1, Q, Cause.CURE);
            w.drain(false);
            for (int i = 0; i < 30 && !w.r.diplomacyStats().aligning(); i++) {
                w.tick += FAST.interval();
                while (!w.r.diplomacyStats().aligning() && w.r.updateDiplomacy(() -> false) > 0) {}
            }
            assertTrue(w.r.diplomacyStats().aligning());
            w.act(0, Q, Cause.TRADE);
            for (int i = 0; i < 20 && w.r.diplomacyStats().aligning(); i++) {
                var newcomer = new PlayerId(new UUID(100, i));
                w.act(0, newcomer, Cause.GUARD_KILLED);
                assertEquals(-10, w.score(1, newcomer));
                w.r.updateDiplomacy(() -> false);
            }
            assertFalse(w.r.diplomacyStats().aligning(), "New entries starved the finite alignment");
            assertEquals(-18, w.score(0, P));
            assertEquals(-2, w.score(1, P));
            assertEquals(3, w.score(0, Q));
            assertEquals(18, w.score(1, Q));
        }
    }

    @Test void signedRemaindersAndClippingUseActualChange() {
        try (var w = new World(101, FAST, 0, 32)) {
            w.treaty(0, 1);
            w.act(0, P, Cause.GUARD_HURT);
            assertEquals(-2, w.score(1, P));
            w.act(0, P, Cause.GUARD_HURT);
            assertEquals(-5, w.score(1, P));
            for (int i = 0; i < 5; i++) w.act(0, P, Cause.GUARD_KILLED);
            assertEquals(-100, w.score(0, P));
            assertEquals(-50, w.score(1, P));
        }
    }

    @Test void opposingFractionsCancelEvenAtTheScoreLimit() {
        var policy = new DiplomacyRules(1024, 200, 10, 25, 45, 6, 30, 2, 4);
        try (var w = new World(91, policy, 0, 64)) {
            for (int i = 0; i < 5; i++) w.act(1, P, Cause.GUARD_KILLED);
            for (int i = 0; i < 4; i++) {
                w.act(1, Q, Cause.RAID);
                w.tick += Reputation.DAY;
            }
            w.treaty(0, 1);
            w.act(0, P, Cause.EMERALD_BLOCK);
            w.act(0, P, Cause.GUARD_HURT);
            w.act(0, Q, Cause.GUARD_HURT);
            w.act(0, Q, Cause.EMERALD_BLOCK);
            w.tick += Reputation.DAY;
            w.act(0, P, Cause.EMERALD_BLOCK);
            w.act(0, Q, Cause.GUARD_HURT);
            assertAll(() -> assertEquals(-100, w.score(1, P)), () -> assertEquals(100, w.score(1, Q)));
            w.tick += Reputation.DAY;
            w.act(0, P, Cause.EMERALD_BLOCK);
            w.act(0, Q, Cause.GUARD_HURT);
            assertEquals(-99, w.score(1, P));
            assertEquals(99, w.score(1, Q));
        }
    }

    @Test void singleTickCannotReplayMissedCycles() {
        try (var w = new World(25, FAST, 0, 128)) {
            w.drain(false);
            w.tick = 24000000;
            w.drain(false);
            assertEquals(1, w.r.diplomacyStats().totals().decisions());
            int dirty = w.store.writes;
            assertEquals(0, w.r.updateDiplomacy(() -> true));
            assertEquals(dirty, w.store.writes);
        }
    }
}
