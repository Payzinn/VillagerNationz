package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.FactionEvent.Kind;
import io.github.villagernations.core.domain.Reputation.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FactionServiceTest {
    private static final DiplomacyRules RULES = DiplomacyRules.DEFAULT;
    private static final PlayerId PLAYER = new PlayerId(new UUID(101, 2));
    private static SettlementId id(int n) { return new SettlementId(new UUID(0, n)); }

    private static class World {
        final SettlementRegistry registry;
        final FactionService f;
        final Diplomacy d;
        final Population population;
        final List<FactionEvent> events = new ArrayList<>();
        long tick;

        World(int count, boolean reverse) {
            var views = new ArrayList<SettlementView>();
            for (int i = 1; i <= count; i++) {
                var chunk = new ChunkKey("minecraft:overworld", i * 2, 0);
                views.add(new SettlementView(id(i), "Village" + i, Optional.of(new SettlementDetails(chunk,
                    "minecraft:village_plains", i * 32, 64, 0, i, 0, i * 13L))));
            }
            if (reverse) Collections.reverse(views);
            registry = new SettlementRegistry(new WorldSnapshot(new UUID(11, 1), 0, views));
            population = new Population(registry.worldId(), x -> registry.find(x).isPresent(), () -> {});
            d = registry.diplomacy();
            f = d.factions();
            f.configure(true, 75, 0, RULES.interval());
        }

        void link(int a, int b, int score, boolean allied) {
            d.restoreLink(id(a), id(b), new Diplomacy.Link(score, allied, allied, 0, Long.MAX_VALUE));
        }

        FactionService.State group(int... members) {
            var state = new FactionService.State(new PoliticalSide(true, new UUID(12, members[0])),
                "Country " + members[0], members[0], 0, id(members[0]));
            f.states.put(state.side, state);
            f.colors.add(state.color);
            for (int i : members) f.attach(state, id(i));
            return state;
        }

        int links() { return registry.snapshot().settlements().stream().mapToInt(s -> d.linkCount(s.id())).sum(); }

        void cycle() {
            tick = f.due;
            int n = 0;
            while (f.ready(tick, Long.MAX_VALUE)) {
                f.step(tick, RULES, population, key -> true);
                if (++n > 5000) fail("Stalled cycle");
            }
            f.publish(events::add);
        }

        Action apply(int serial, Cause cause) {
            var action = new Action(new UUID(23, serial), tick, new Pair(PLAYER, id(1)), cause);
            var change = registry.reputation().apply(action, tick, ReputationRules.DEFAULT, "A").orElseThrow();
            d.distribute(change, RULES, k -> true);
            return action;
        }

        int score(int index) { return registry.reputation().score(new Pair(PLAYER, id(index))); }
        void scores(int... values) {
            for (int i = 0; i < values.length; i++) assertEquals(values[i], score(i + 1));
        }
    }

    @Test void foundersNeedThreeIntervalsAndChainNeedsSeparateVotes() {
        var world = new World(3, false);
        world.link(1, 2, 95, true);
        world.link(2, 3, 95, true);
        world.cycle();
        world.cycle();
        assertTrue(world.f.owners.isEmpty());
        for (int i = 0; i < 500 && world.f.owners.size() < 3; i++) world.cycle();
        assertEquals(3, world.f.owners.size());
        assertEquals(List.of(Kind.CREATED, Kind.MEMBER_JOINED), world.events.stream()
            .map(FactionEvent::kind).filter(k -> k == Kind.CREATED || k == Kind.MEMBER_JOINED).toList());
        assertTrue(world.events.get(world.events.size() - 1).due() > world.events.get(0).due());
        assertEquals(3, world.events.get(0).participants().size());
        assertNull(world.d.direct(id(1), id(3)));
        assertEquals(2, world.links());
        assertEquals(0, world.registry.reputation().size());
        assertTrue(world.f.refusals > 0);
    }

    @Test void competitionUsesSupportThenAgeThenCanonicalOrderAndOneAdmission() {
        var w = new World(5, false);
        var target = w.group(1, 2);
        w.link(1, 3, 50, true);
        w.link(1, 4, 50, true);
        w.link(1, 5, 50, true);
        w.link(3, 5, 50, true);
        var r = w.f.round;
        r.phase = FactionService.Phase.ADMIT;
        for (int n : new int[]{5, 4, 3}) {
            r.approved.add(new FactionService.Bid(new FactionService.Pair(w.f.side(id(n)), target.side),
                id(1), n == 5 ? 500 : 600, 150));
        }
        r.approved.add(new FactionService.Bid(new FactionService.Pair(id(3), id(5)), id(5), 700, 149));
        w.cycle();
        assertEquals(Set.of(id(1), id(2), id(3)), target.members);
        assertEquals(1, w.f.states.size());
        assertEquals(0, w.f.refusals);
    }

    @Test void membershipHasPriorityAndNoRelayOrNewQuotas() {
        var w = new World(5, false);
        w.group(1, 2, 3);
        w.link(1, 2, 80, true);
        w.link(1, 4, 80, true);
        w.link(4, 5, 80, true);
        var action = w.apply(1, Cause.GUARD_KILLED);
        w.scores(-20, -15, -15, -10, 0);
        w.f.round.phase = FactionService.Phase.LEAVE;
        w.f.round.leaving.put(w.f.side(id(2)), new TreeSet<>(ContactIndex.ORDER));
        w.f.round.leaving.firstEntry().getValue().add(id(2));
        w.cycle();
        assertEquals(w.tick + 4L * RULES.interval(), w.f.pause.get(id(2)));
        assertTrue(w.registry.reputation().apply(action, w.tick, ReputationRules.DEFAULT, "A").isEmpty());
        w.apply(2, Cause.GUARD_KILLED);
        w.scores(-40, -25, -30, -20, 0);
        for (int i = 3; i < 7; i++) w.apply(i, Cause.EMERALD);
        w.scores(-36, -23, -27, -18, 0);
        var row = w.registry.reputation().snapshot().get(new Pair(PLAYER, id(3)));
        assertEquals(0, row.gifts());
        assertEquals(0, w.registry.reputation().score(new Pair(new PlayerId(new UUID(1, 11)), id(3))));
        w.f.configure(true, 10, w.tick, RULES.interval());
        w.link(1, 3, 70, true);
        w.apply(7, Cause.CURE);
        w.scores(-16, -13, -25, -8, 0);
        assertTrue(new World(5, false).f.states.isEmpty());
    }

    @Test void cappedDeltaAndSuspensionDoNotCreateRetroactiveCredit() {
        var w = new World(3, false);
        var state = w.group(1, 2, 3);
        w.link(1, 2, 80, true);
        for (int i = 0; i < 5; i++) w.apply(i, Cause.GUARD_KILLED);
        for (int i = 5; i < 7; i++) assertTrue(w.registry.reputation().apply(new Action(new UUID(23, i), w.tick,
            new Pair(PLAYER, id(1)), Cause.GUARD_KILLED), w.tick, ReputationRules.DEFAULT, "A").isEmpty());
        w.scores(-100, -75, -75);
        w.f.configure(false, 75, 1, RULES.interval());
        w.tick = 1000000;
        w.apply(99, Cause.CURE);
        w.scores(-80, -65, -75);
        assertFalse(w.f.ready(w.tick, Long.MAX_VALUE));
        w.f.destroyed(id(3), w.tick, w.population, x -> !x.equals(id(3)));
        assertEquals(2, state.members.size());
        w.f.configure(true, 75, w.tick, RULES.interval());
        assertEquals(w.tick + RULES.interval(), w.f.due);
        assertTrue(w.f.owners.containsKey(id(2)));
        w.scores(-80, -65, -75);
        for (int i = 1; i <= 9; i++) {
            w.tick += Reputation.DAY;
            w.apply(100 + i, Cause.CURE);
        }
        assertTrue(w.registry.reputation().apply(new Action(new UUID(23, 110), w.tick,
            new Pair(PLAYER, id(1)), Cause.RAID), w.tick, ReputationRules.DEFAULT, "A").isEmpty());
        w.scores(100, 70, -75);
    }

    @Test void aggregatesFollowBirthLandAndConfirmedDeathWithoutMovingTheCapital() {
        var w = new World(4, false);
        var g = w.group(1, 2, 3, 4);
        var key = new FactionId(g.side.id());
        var npc = new UUID(5, 9);
        w.population.join(npc, Optional.empty(), Optional.of(id(4))).orElseThrow();
        w.population.leave(npc, NpcView.Presence.UNLOADED, 1);
        assertEquals(1, w.f.snapshot(key, w.population).orElseThrow().population());
        w.registry.territories().tick(1, 200, 200, true, w.population::census, k -> Optional.empty(), () -> true);
        var snapshot = w.f.snapshot(key, w.population).orElseThrow();
        assertEquals(4, snapshot.chunks());
        assertEquals(id(1), g.capital);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.membership().members().clear());
        w.f.destroyed(id(1), 2, w.population, x -> !x.equals(id(1)));
        assertEquals(id(4), g.capital);
        w.population.leave(npc, NpcView.Presence.DECEASED, 3);
        assertEquals(0, w.f.snapshot(key, w.population).orElseThrow().population());
        w.f.destroyed(id(4), 4, w.population, x -> !x.equals(id(4)));
        assertEquals(id(2), g.capital);
        w.f.destroyed(id(2), 5, w.population, x -> false);
        w.f.publish(w.events::add);
        assertTrue(w.f.snapshot(key, w.population).isEmpty());
        assertEquals(2, w.events.stream().filter(e -> e.kind() == Kind.CAPITAL_CHANGED).count());
        assertEquals(1, w.events.stream().filter(e -> e.kind() == Kind.DISSOLVED).count());
        assertEquals(4, w.events.stream().filter(e -> e.kind() == Kind.MEMBER_LEFT).count());
        assertEquals(4, snapshot.membership().members().size());
    }

    @Test void foreignPositionIsSharedButLocalLinksAreNotCloned() {
        var w = new World(6, false);
        var g = w.group(1, 2, 3);
        var h = w.group(4, 5);
        w.link(1, 4, -68, false);
        w.link(2, 5, 95, true);
        w.link(3, 6, 70, true);
        w.cycle();
        var pair = new FactionService.Pair(g.side, h.side);
        var link = w.f.office.links.get(pair);
        assertEquals(13, link.score());
        assertFalse(link.allied());
        assertNull(w.d.direct(id(3), id(4)));
        assertFalse(w.f.permits(id(2), id(6), 8));
        assertTrue(w.f.permits(id(2), id(3), 8));
        assertEquals(w.f.position(id(2), id(4), x -> true), w.f.position(id(5), id(1), x -> true));
        w.f.destroyed(id(1), w.tick, w.population, x -> !x.equals(id(1)));
        assertSame(link, w.f.office.links.get(pair));
        for (int i = 0; i < 500; i++) w.cycle();
        var kinds = w.events.stream().map(FactionEvent::kind).toList();
        assertTrue(kinds.containsAll(Set.of(Kind.ALLIANCE_FORMED, Kind.ALLIANCE_BROKEN, Kind.ALLIANCE_REFUSED)));
        assertEquals(3, w.links());
        assertEquals(w.events.size(), w.events.stream().map(FactionEvent::eventId).distinct().count());
    }

    @Test void foreignCapacityCountsExistingLocalTreaties() {
        var w = new World(12, false);
        var g = w.group(1, 2);
        for (int i = 4; i <= 10; i++) w.link(3, i, 75, true);
        var independent = w.f.side(id(3));
        assertTrue(w.f.office.capacity(independent));
        var pair = new FactionService.Pair(g.side, independent);
        w.f.office.put(pair, new Diplomacy.Link(50, true, true, 0, 0));
        assertFalse(w.f.office.capacity(independent));
        assertFalse(w.f.permits(id(3), id(11), 8));
        w.apply(1, Cause.GUARD_KILLED);
        w.scores(-20, -15, 0);
        w.f.destroyed(id(1), 0, w.population, k -> !k.equals(id(1)));
        assertTrue(w.f.office.capacity(independent));
        assertEquals(7, w.d.treaties(id(3)));
        assertTrue(w.f.office.links.isEmpty());
    }

    @Test void corruptOrDuplicateMembershipIsRejectedBeforeUse() {
        var w = new World(4, false);
        var a = w.group(1, 2);
        var b = w.group(3, 4);
        var good = w.f.save();
        var restored = new World(4, true);
        restored.f.restore(good);
        assertArrayEquals(good, restored.f.save());
        a.capital = id(4);
        assertThrows(IllegalArgumentException.class, () -> new World(4, false).f.restore(w.f.save()));
        a.capital = id(1);
        b.members.add(id(2));
        assertThrows(IllegalArgumentException.class, () -> new World(4, false).f.restore(w.f.save()));
        assertThrows(IllegalArgumentException.class, () -> new World(3, false).f.restore(good));
        assertThrows(IllegalArgumentException.class, () -> new World(4, false).f.restore(Arrays.copyOf(good, good.length - 1)));
    }

    @Test void noDepartureUntilThreePoorReviewsAndRefoundingHasNewIdentity() {
        var w = new World(3, false);
        var original = w.group(1, 2);
        w.link(1, 2, -85, true);
        w.cycle();
        w.cycle();
        assertEquals(2, w.f.discontent.get(id(1)));
        assertSame(original, w.f.owners.get(id(2)));
        for (int i = 0; i < 200 && !w.f.states.isEmpty(); i++) w.cycle();
        assertTrue(w.f.states.isEmpty());
        assertTrue(w.events.stream().anyMatch(e -> e.kind() == Kind.MEMBER_LEFT
            && e.reason() == FactionEvent.Reason.VOLUNTARY));
        assertEquals(1, w.events.stream().filter(e -> e.kind() == Kind.DISSOLVED).count());
        assertTrue(w.d.direct(id(1), id(2)).allied());
        for (int i = 0; i < 3; i++) {
            w.cycle();
            assertTrue(w.f.states.isEmpty());
        }
        for (int i = 0; i < 3000 && w.f.states.isEmpty(); i++) w.cycle();
        assertFalse(w.f.states.isEmpty());
        assertNotEquals(original.side, w.f.side(id(1)));
    }

    @Test void absentContactsDoNotBecomeOpinionsAndNoDiscontentIsInvented() {
        var w = new World(5, false);
        w.group(1, 2);
        w.group(3, 4);
        for (int i = 0; i < 10; i++) w.cycle();
        assertTrue(w.f.discontent.isEmpty());
        assertEquals(DiplomaticRelationView.Status.UNKNOWN, w.f.position(id(1), id(3), x -> true).orElseThrow().status());
        assertTrue(w.f.office.links.isEmpty());
        assertEquals(0, w.links());
    }

    @Test void commonEnemyOnMixedBorderUsesDirectAndForeignThreats() {
        var w = new World(4, false);
        var state = w.group(1, 2);
        w.link(3, 4, -90, false);
        w.link(1, 3, 40, false);
        w.link(2, 4, -90, false);
        w.cycle();
        var pair = new FactionService.Pair(w.f.side(id(3)), state.side);
        var context = new Politics.Context(w.d.traits(id(3)), state.personality(), 64, false, true, 40, false, 0, false);
        var expected = Politics.decide(context, RULES, FactionPolitics.seed(w.registry.worldId(), pair.a(),
            pair.b(), w.f.due, 5), true, true);
        w.cycle();
        assertEquals(expected.score(), w.f.office.links.get(pair).score());
        assertEquals(expected.result() == Politics.Result.FORMED, w.f.office.links.get(pair).allied());
        assertEquals(3, w.links());
    }

    private record Trace(List<FactionEvent> events, byte[] factions, Diplomacy.Totals direct) {}

    private Trace simulate(int budget, boolean reverse, boolean resume, boolean enabled) {
        World w = new World(12, reverse);
        if (!enabled) w.f.configure(false, 75, 0, RULES.interval());
        var events = new ArrayList<FactionEvent>();
        var restored = EnumSet.noneOf(FactionService.Phase.class);
        for (int k = 0; k <= 150; k++) {
            long now = k * 48000L;
            int calls = 0;
            while (true) {
                int[] remaining = {budget};
                int n = w.d.tick(now, RULES, w.population, 0, x -> true, e -> {}, p -> {}, () -> --remaining[0] > 0);
                assertTrue(n <= budget && ++calls < 10000);
                w.f.publish(events::add);
                if (n == 0) break;
                if (resume && restored.add(w.f.round.phase)) {
                    var copy = new World(12, !reverse);
                    var schedules = new HashMap<SettlementId, Diplomacy.Schedule>();
                    for (int i = 1; i <= 12; i++) {
                        var key = id(i);
                        schedules.put(key, w.d.schedule(key));
                        w.d.visitLinks(key, (other, link) -> copy.d.restoreLink(key, other, link));
                    }
                    copy.d.restore(schedules, w.d.diagnostics().totals(), w.d.progress());
                    copy.f.restore(w.f.save());
                    assertArrayEquals(w.f.save(), copy.f.save());
                    w = copy;
                }
            }
        }
        if (resume) assertTrue(restored.containsAll(EnumSet.allOf(FactionService.Phase.class)));
        assertEquals(0, w.f.skipped);
        return new Trace(events, w.f.save(), w.d.diagnostics().totals());
    }

    @Test void registrationBudgetsAndMidRoundRestartsPreserveHistory() {
        var original = simulate(32, false, false, true);
        assertFalse(original.events.isEmpty());
        for (int limit : List.of(1, 8)) {
            var copy = simulate(limit, true, limit == 1, true);
            assertEquals(original.events, copy.events);
            assertEquals(original.direct, copy.direct);
            assertArrayEquals(original.factions, copy.factions);
        }
        var disabled = simulate(32, true, false, false);
        assertTrue(disabled.events.isEmpty());
        assertEquals(disabled.direct, simulate(1, false, false, false).direct);
    }
}
