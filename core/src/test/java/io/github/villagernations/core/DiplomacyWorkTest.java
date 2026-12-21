package io.github.villagernations.core;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import io.github.villagernations.core.domain.Reputation.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiplomacyWorkTest {
    private static final DiplomacyRules RULES = new DiplomacyRules(1024, 200, 50, 99, 99, 1, 1, 2, 4);
    private static final PlayerId LAST = player(9999);
    private static PlayerId player(int i) { return new PlayerId(new UUID(100, i)); }

    private static final class Fixture implements AutoCloseable {
        final InMemoryWorldRepository store = new InMemoryWorldRepository();
        final List<DiplomaticEvent> events = new ArrayList<>();
        final WorldRuntime r;
        final List<SettlementId> ids = new ArrayList<>();
        long tick;

        Fixture(int count) { this(count, 16); }

        Fixture(int count, int spacing) {
            r = new WorldRuntime(store, () -> tick, () -> new UUID(58, 1));
            r.configureDiplomacy(() -> RULES, () -> 100, events::add);
            for (int i = 0; i < count; i++) {
                int x = i * spacing;
                ids.add(state().register(site(x, "villagernations:bell"), 0,
                    SettlementDetails.Origin.ARTIFICIAL).orElseThrow().id());
            }
            ids.sort(Comparator.comparing(SettlementId::value));
        }

        VillageSite site(int x, String structure) {
            return new VillageSite(new ChunkKey("minecraft:overworld", x >> 4, 0), structure, x, 64, 0);
        }

        SettlementRegistry state() { return store.registry().orElseThrow(); }
        Diplomacy graph() { return state().diplomacy(); }

        void expire(int i) {
            var pop = r.populationStore();
            var id = ids.get(i);
            for (int n = 0; n < 3; n++) pop.join(new UUID(i, n), Optional.empty(), Optional.of(id)).orElseThrow();
            pop.trackFromFounding(id);
            for (int n = 0; n < 3; n++) pop.leave(new UUID(i, n), NpcView.Presence.DECEASED, tick);
        }

        int work(int budget) {
            int[] remaining = {budget};
            int n = r.updateDiplomacy(() -> --remaining[0] > 0);
            assertTrue(n <= budget);
            return n;
        }

        void drain(int budget) {
            for (int i = 0; i < 50000; i++) if (work(budget) == 0) return;
            fail("Stalled work");
        }

        void restoreTotals(long contacts, long formed) {
            var schedules = new HashMap<SettlementId, Diplomacy.Schedule>();
            for (var id : ids) schedules.put(id, graph().schedule(id));
            graph().restore(schedules, new Diplomacy.Totals(contacts + formed, contacts, formed, formed, 0, 0),
                new Diplomacy.Progress(List.of(), false, 0, Set.of()));
        }

        void seedLedger() {
            var entries = new LinkedHashMap<Pair, Entry>();
            for (int i = 0; i < 10000; i++) {
                entries.put(new Pair(player(i), ids.get(0)), new Entry(-80, 0, 0, 0, false, false, Set.of(new UUID(0, i))));
            }
            state().reputation().restore(entries.size(), entries);
        }

        @Override public void close() { r.close(); }
    }

    private record Replay(List<DiplomaticEvent> events, Map<Pair, Entry> ledger, Diplomacy.Diagnostics stats,
                          List<Diplomacy.Schedule> appointments, List<List<SettlementId>> allies) {}

    // E05 keeps the signed carry separate: -8 with +80 hundredths still displays -8.
    private record Balance(int whole, int carry) {
        Balance change(int units) {
            int sum = carry + units;
            return new Balance(whole + sum / 100, sum % 100);
        }
    }

    private Replay replay(int budget) {
        try (var f = new Fixture(4)) {
            f.seedLedger();
            f.drain(budget);
            f.tick = 200;
            for (int i = 0; i < 32; i += budget) assertEquals(budget, f.work(budget));
            var stats = f.r.diplomacyStats();
            assertEquals(6, stats.totals().decisions());
            assertTrue(stats.alignments() > 1 && stats.remaining() > 9000);
            var formed = f.events.stream().filter(e -> e.kind() == DiplomaticEvent.Kind.FORMED).toList();
            var ids = f.ids;
            for (var edge : List.of(List.of(0, 1), List.of(2, 3), List.of(0, 2))) {
                assertTrue(formed.stream().anyMatch(e -> e.first().equals(ids.get(edge.get(0)))
                    && e.second().equals(ids.get(edge.get(1)))), edge.toString());
            }

            // Compare against a sequential reference, including rows first created by another treaty.
            var expected = new HashMap<SettlementId, Balance>();
            for (var id : ids) expected.put(id, new Balance(0, 0));
            expected.put(ids.get(0), new Balance(-80, 0));
            for (var e : formed) {
                var a = expected.get(e.first());
                var b = expected.get(e.second());
                int delta = (b.whole - a.whole) * 10;
                expected.put(e.first(), a.change(delta));
                expected.put(e.second(), b.change(-delta));
            }
            var action = new Action(new UUID(77, 1), f.tick, new Pair(LAST, ids.get(2)), Cause.CURE);
            f.r.record(action).orElseThrow();
            assertTrue(f.r.record(action).isEmpty());
            expected.compute(ids.get(2), (id, value) -> new Balance(value.whole + 20, value.carry));
            for (var ally : f.r.queries().allies(ids.get(2))) expected.compute(ally, (id, value) -> value.change(1000));

            // New arrivals cannot move any frozen upper bound.
            for (int i = 0; i < 128; i++) {
                var newcomer = new Pair(player(20000 + i), ids.get(0));
                f.r.record(new Action(new UUID(79, i), f.tick, newcomer, Cause.GUARD_KILLED)).orElseThrow();
                assertEquals(budget, f.work(budget));
            }
            f.drain(budget);
            assertFalse(f.r.diplomacyStats().aligning());
            var ledger = f.state().reputation().snapshot();
            for (var id : ids) {
                var entry = ledger.get(new Pair(LAST, id));
                assertEquals(expected.get(id), new Balance(entry.score(), entry.remainder()));
            }
            return new Replay(f.events, ledger, f.r.diplomacyStats(),
                ids.stream().map(f.graph()::schedule).toList(), ids.stream().map(f.r.queries()::allies).toList());
        }
    }

    @Test void overlappingTreatiesMatchSequentialScoresAndAllBudgets() {
        var single = replay(1);
        for (int budget : new int[]{8, 32}) {
            var other = replay(budget);
            assertEquals(single.stats, other.stats);
            assertEquals(single.appointments, other.appointments);
            assertEquals(single.events, other.events);
            assertEquals(single.allies, other.allies);
            assertTrue(single.ledger.equals(other.ledger), "Scores or event tokens changed with batch size");
        }
    }

    @Test void aCommonEnemyAndSharedAlliesUseTheSamePoliticalOrderWhileAligning() {
        try (var fast = new Fixture(5); var reference = new Fixture(5)) {
            for (var f : List.of(fast, reference)) {
                for (int i = 0; i < 4; i++) {
                    f.graph().restoreLink(f.ids.get(i), f.ids.get(4),
                        new Diplomacy.Link(-100, false, false, 0, Long.MAX_VALUE));
                }
                f.restoreTotals(4, 0);
                if (f == fast) f.seedLedger();
                f.drain(8);
                f.tick = 200;
            }
            reference.drain(1);
            fast.work(32);
            assertTrue(fast.r.diplomacyStats().aligning());
            assertEquals(reference.events, fast.events);
            assertEquals(reference.r.diplomacyStats().totals(), fast.r.diplomacyStats().totals());
            for (var id : fast.ids) {
                assertEquals(reference.r.queries().allies(id), fast.r.queries().allies(id));
                for (var peer : fast.ids) {
                    if (!id.equals(peer)) assertEquals(reference.r.queries().relation(id, peer),
                        fast.r.queries().relation(id, peer));
                }
            }
        }
    }

    @Test void retirementAtTenFiftyAndNinetyPercentRetainsOnlyLiveDecisions() {
        for (int deaths : new int[]{10, 50, 90}) try (var f = new Fixture(100)) {
            f.drain(32);
            f.tick = 200;
            f.drain(32);
            long contacts = f.r.diplomacyStats().totals().contacts();
            for (int i = 0; i < deaths; i++) f.expire(i);
            f.tick += 99;
            assertEquals(0, f.work(1));
            f.tick++;
            f.drain(8);
            var stats = f.r.diplomacyStats();
            assertEquals(100 - deaths, stats.queued());
            assertEquals(deaths, stats.retired());
            assertEquals(contacts, stats.totals().contacts());
            assertEquals(2 * (stats.totals().formed() - stats.totals().broken()),
                f.ids.stream().mapToInt(id -> f.r.queries().allies(id).size()).sum());
            for (int i = 0; i < deaths; i++) {
                var id = f.ids.get(i);
                assertTrue(f.r.queries().allies(id).isEmpty());
                assertEquals(Long.MAX_VALUE, f.r.nextDiplomacy(id));
                f.graph().visitLinks(id, (peer, edge) -> assertFalse(edge.allied()));
            }
            long before = stats.totals().decisions();
            f.tick = 400;
            f.drain(32);
            assertTrue(f.r.diplomacyStats().totals().decisions() > before);
            assertEquals(contacts, f.r.diplomacyStats().totals().contacts());
            assertEquals(f.events.size(), f.events.stream().map(DiplomaticEvent::eventId).distinct().count());
        }
    }

    @Test void retirementMidScanAndReplacementHaveSeparateIdentities() {
        try (var f = new Fixture(40)) {
            var old = f.ids.get(1);
            f.expire(1);
            f.work(1);
            f.tick = 100;
            f.drain(1);
            assertEquals(39, f.r.diplomacyStats().queued());
            long known = f.r.diplomacyStats().totals().contacts();
            int x = f.r.queries().settlement(old).orElseThrow().details().orElseThrow().x();
            var replacement = f.r.observe(f.site(x, "minecraft:village_plains")).orElseThrow().id();
            f.drain(1);
            assertNotEquals(old, replacement);
            assertTrue(f.graph().retired(old));
            assertEquals(known + 39, f.r.diplomacyStats().totals().contacts());
            assertEquals(40, f.r.diplomacyStats().queued());
        }
    }

    @Test void reducedAdmissionLimitKeepsEightOldTreatiesAndRejectsANinth() {
        try (var f = new Fixture(10)) {
            var graph = f.graph();
            var first = f.ids.get(0);
            var locked = new Diplomacy.Link(80, true, true, 0, Long.MAX_VALUE);
            for (int i = 1; i <= 8; i++) graph.restoreLink(first, f.ids.get(i), locked);
            f.restoreTotals(8, 8);
            var reduced = new DiplomacyRules(1024, 200, 50, 99, 99, 1, 1, 2, 4, 2);
            f.r.configureDiplomacy(() -> reduced, () -> 100, f.events::add);
            for (int cycle = 0; cycle <= 40; cycle++) {
                f.tick = cycle * 200L;
                f.drain(8);
                assertEquals(f.ids.subList(1, 9), f.r.queries().allies(first));
            }
        }
    }

    @Test void newTreatiesResumeOnlyBelowTheAdmissionLimit() {
        try (var f = new Fixture(4)) {
            var a = f.ids.get(0);
            for (int i = 1; i < 3; i++) {
                f.graph().restoreLink(a, f.ids.get(i), new Diplomacy.Link(80, true, true, 0, Long.MAX_VALUE));
            }
            f.restoreTotals(2, 2);
            var reduced = new DiplomacyRules(1024, 200, 50, 99, 99, 1, 1, 2, 4, 1);
            f.r.configureDiplomacy(() -> reduced, () -> 100, f.events::add);
            f.expire(1);
            f.drain(32);
            f.tick = 200;
            f.drain(32);
            assertEquals(List.of(f.ids.get(2)), f.r.queries().allies(a));
            f.expire(2);
            f.tick += 100;
            f.drain(32);
            assertTrue(f.r.queries().allies(a).isEmpty());
            for (int i = 0; i < 20 && f.r.queries().allies(a).isEmpty(); i++) {
                f.tick += 200;
                f.drain(32);
            }
            assertEquals(List.of(f.ids.get(3)), f.r.queries().allies(a));
        }
    }

    @Test void legacyDataBoundStillRejectsNineTreaties() {
        try (var f = new Fixture(10)) {
            var locked = new Diplomacy.Link(80, true, true, 0, Long.MAX_VALUE);
            for (int i = 1; i <= 8; i++) f.graph().restoreLink(f.ids.get(0), f.ids.get(i), locked);
            assertThrows(IllegalArgumentException.class, () -> f.graph().restoreLink(f.ids.get(0), f.ids.get(9), locked));
        }
    }

    @Test void independentJobsMakeProgressEvenAtCapacity() {
        pressure(false);
        pressure(true);
    }

    private void pressure(boolean smallLedgers) {
        try (var f = new Fixture(96, 8192)) {
            // Previously discovered contacts survive a reduction in radius.
            for (int i = 0; i < f.ids.size(); i += 2) {
                f.graph().restoreLink(f.ids.get(i), f.ids.get(i + 1), new Diplomacy.Link(90, false, false, 0, 0));
            }
            f.restoreTotals(48, 0);
            f.seedLedger();
            if (smallLedgers) {
                for (int i = 2; i < 96; i += 2) {
                    var pair = new Pair(player(50000 + i), f.ids.get(i));
                    f.r.record(new Action(new UUID(17, i), 0, pair, Cause.CURE)).orElseThrow();
                }
            }
            f.drain(32);
            f.tick = 200;
            for (int i = 0; i < 10; i++) f.work(32);
            assertTrue(f.r.diplomacyStats().aligning());
            assertEquals(48, f.r.diplomacyStats().totals().decisions());
            if (smallLedgers) {
                assertTrue(f.r.diplomacyStats().alignments() < Diplomacy.MAX_ALIGNMENTS);
                assertTrue(f.r.diplomacyStats().remaining() < 10000);
            } else {
                assertEquals(1, f.r.diplomacyStats().alignments());
            }
            f.drain(32);
        }
    }

    @Test void diagnosticsSeparateFutureFromOverdueAndCountSkippedIntervals() {
        try (var f = new Fixture(4)) {
            f.drain(1);
            assertEquals(0, f.r.diplomacyStats().overdue());
            f.tick = 650;
            assertEquals(4, f.r.diplomacyStats().overdue());
            assertEquals(450, f.r.diplomacyStats().lateness());
            f.drain(8);
            assertEquals(8, f.r.diplomacyStats().skipped());
            assertEquals(4, f.r.diplomacyStats().queued());
            assertEquals(0, f.r.diplomacyStats().overdue());
        }
    }
}
