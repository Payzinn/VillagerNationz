package io.github.villagernations.core;

import static org.junit.jupiter.api.Assertions.*;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.NpcView.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class PopulationTest {
    private static final UUID WORLD = new UUID(42, 1);
    private static final UUID NPC = new UUID(1, 2);
    private static final SettlementId A = new SettlementId(new UUID(3, 4));
    private static final SettlementId B = new SettlementId(new UUID(5, 6));
    private static final SettlementId C = new SettlementId(new UUID(7, 8));

    @Test
    void unseenResidentsCanReturnAfterTheLastObservedDeath() {
        var pop = new Population(WORLD, A::equals, () -> {});
        pop.join(NPC, Optional.empty(), Optional.of(A));
        pop.leave(NPC, Presence.DECEASED, 10);
        assertEquals(PopulationView.Status.INCOMPLETE, pop.census(A).status(100000, 0));
        assertTrue(pop.census(A).emptySince().isEmpty());
        var late = pop.join(new UUID(42, 42), Optional.empty(), Optional.of(A)).orElseThrow();
        assertEquals(Optional.of(A), late.settlement());
        assertEquals(1, pop.census(A).total());
    }

    @Test
    void movementReloadConversionAndDeathAreIdempotent() {
        var repo = new InMemoryWorldRepository();
        repo.save(new WorldSnapshot(WORLD, 0, List.of(new SettlementView(A, "А"), new SettlementView(B, "Б"))));
        try (var runtime = new WorldRuntime(repo, () -> 1, () -> WORLD)) {
            var api = runtime.queries();
            var pop = runtime.populationStore();
            var resident = pop.join(NPC, Optional.empty(), Optional.of(A)).orElseThrow();
            var id = resident.id();
            assertEquals(resident, pop.join(NPC, Optional.empty(), Optional.of(B)).orElseThrow());
            assertEquals(2, repo.writes);
            assertEquals(List.of(id), api.members(A));
            assertThrows(UnsupportedOperationException.class, api.members(A)::clear);
            pop.leave(NPC, Presence.UNLOADED, 1);
            pop.leave(NPC, Presence.UNLOADED, 2);
            assertEquals(1, api.population(A).orElseThrow().unloaded());
            assertEquals(0, pop.census(B).total());
            assertEquals(resident, pop.join(NPC, Optional.of(id), Optional.of(B)).orElseThrow());
            assertEquals(2, repo.writes);
            var zombie = new UUID(1, 3);
            var cured = new UUID(1, 4);
            pop.leave(NPC, Presence.UNKNOWN, 3);
            assertEquals(1, pop.census(A).unknown());
            assertEquals(id, pop.convert(NPC, zombie, Form.ZOMBIE_VILLAGER).orElseThrow().id());
            pop.leave(NPC, Presence.DECEASED, 4);
            assertTrue(pop.convert(NPC, zombie, Form.ZOMBIE_VILLAGER).isEmpty());
            assertEquals(1, pop.census(A).converted());
            assertEquals(id, pop.convert(zombie, cured, Form.VILLAGER).orElseThrow().id());
            assertEquals(Optional.of(A), api.npc(id).orElseThrow().settlement());
            assertTrue(pop.join(NPC, Optional.of(id), Optional.of(B)).isEmpty());
            pop.leave(cured, Presence.DECEASED, 5);
            pop.leave(cured, Presence.DECEASED, 8);
            assertEquals(0, pop.census(A).total());
            assertEquals(PopulationView.Status.INCOMPLETE, pop.census(A).status(10, 5));
            assertTrue(pop.join(cured, Optional.empty(), Optional.of(B)).isEmpty());
            assertEquals(Presence.DECEASED, api.npc(id).orElseThrow().presence());
        }
    }

    @Test
    void identicalPhysicalUuidsInDifferentWorldsAreIndependent() {
        var first = new InMemoryWorldRepository();
        var second = new InMemoryWorldRepository();
        try (var a = new WorldRuntime(first, () -> 1, () -> WORLD);
             var b = new WorldRuntime(second, () -> 1, () -> new UUID(33, 99))) {
            var site = new VillageSite(new ChunkKey("test:level", 0, 0), "other:village", 0, 0, 0);
            var view = a.observe(site).orElseThrow();
            assertEquals(SettlementDetails.Origin.EXTERNAL, view.details().orElseThrow().origin());
            var row = first.population().join(NPC, Optional.empty(), Optional.of(view.id())).orElseThrow();
            var other = second.population().join(NPC, Optional.empty(), Optional.of(view.id())).orElseThrow();
            assertNotEquals(row.id(), other.id());
            assertTrue(other.settlement().isEmpty());
            assertTrue(b.queries().npc(row.id()).isEmpty());
            assertTrue(first.population().join(new UUID(9, 9), Optional.of(row.id()), Optional.empty()).isEmpty());
            assertEquals(1, a.queries().population(view.id()).orElseThrow().total());
        }
    }

    @Test
    void mixedBirthAndUnknownParents() {
        var a = Optional.of(A);
        var b = Optional.of(B);
        var c = Optional.of(C);
        Optional<SettlementId> none = Optional.empty();
        assertEquals(a, Population.inherit(NPC, a, a, b));
        assertEquals(b, Population.inherit(NPC, a, b, b));
        assertEquals(a, Population.inherit(NPC, none, a, b));
        assertEquals(c, Population.inherit(NPC, none, none, c));
        assertEquals(none, Population.inherit(NPC, none, none, none));
        var selected = Population.inherit(NPC, a, b, c);
        assertTrue(Set.of(a, b).contains(selected));
        assertEquals(selected, Population.inherit(NPC, b, a, c));
    }

    @Test
    void foundingRequiresContinuousProofAndCommitsBeforeEvent() {
        var clock = new long[1];
        var repo = new InMemoryWorldRepository();
        var events = new ArrayList<SettlementRegistered>();
        try (var runtime = new WorldRuntime(repo, () -> clock[0], () -> WORLD, event -> {
            assertEquals(3, repo.population().census(event.id()).total());
            events.add(event);
        })) {
            var village = new VillageSite(new ChunkKey("test:world", 0, 0), "test:bell", 2, 60, 2);
            var ids = List.of(NPC, new UUID(4, 5), new UUID(5, 6));
            for (var id : ids) repo.population().join(id, Optional.empty(), Optional.empty());
            var proof = new Founding();
            for (; clock[0] < Founding.REQUIRED_TICKS; clock[0]++) {
                assertFalse(proof.observe(clock[0], 3, 3, true, false));
            }
            assertTrue(runtime.found(proof, village, ids, 2, true, false).isEmpty());
            assertFalse(proof.observe(++clock[0], 3, 3, true, false));
            clock[0] += 10;
            assertFalse(proof.observe(clock[0], 3, 3, true, false));
            assertFalse(proof.observe(++clock[0], 3, 3, true, true));
            assertFalse(proof.observe(++clock[0], 3, 3, false, false));
            assertFalse(proof.observe(++clock[0], 2, 3, true, false));
            for (int i = 0; i < Founding.REQUIRED_TICKS; i++) {
                assertFalse(proof.observe(++clock[0], 3, 3, true, false));
            }
            clock[0]++;
            var created = runtime.found(proof, village, ids, 3, true, false).orElseThrow();
            assertEquals(SettlementDetails.Origin.ARTIFICIAL, created.details().orElseThrow().origin());
            assertTrue(runtime.found(proof, village, ids, 3, true, false).isEmpty());
            var pop = repo.population();
            assertTrue(pop.census(created.id()).trackedFromFounding());
            long death = clock[0] + 1;
            for (var id : ids) pop.leave(id, Presence.DECEASED, death);
            pop.leave(ids.get(2), Presence.DECEASED, death + 3);
            assertEquals(PopulationView.Status.ABANDONED, pop.census(created.id()).status(death + 4, 5));
            assertEquals(PopulationView.Status.DESTROYED, pop.census(created.id()).status(death + 5, 5));
            assertEquals(List.of(new SettlementRegistered(created.id(), SettlementDetails.Origin.ARTIFICIAL)), events);
        }
    }

    @Test
    void profileIndexedCensusAndIdentity() {
        var memory = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        for (int sites : List.of(10, 50, 100, 1000)) {
            int n = sites * 10;
            var ids = new ArrayList<NpcId>();
            var owners = new ArrayList<SettlementId>();
            for (int i = 0; i < sites; i++) owners.add(new SettlementId(new UUID(1, i)));
            var pop = new Population(WORLD, id -> true, () -> {});
            long before = memory.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < n; i++) {
                ids.add(pop.join(new UUID(0, i), Optional.empty(), Optional.of(owners.get(i % sites))).orElseThrow().id());
            }
            long allocated = memory.getCurrentThreadAllocatedBytes() - before;
            int samples = 100000;
            for (int pass = 0; pass < 2; pass++) {
                int total = 0;
                long bytes = memory.getCurrentThreadAllocatedBytes();
                long start = System.nanoTime();
                for (int i = 0; i < samples; i++) {
                    var row = pop.find(ids.get(i % n)).orElseThrow();
                    total += pop.census(row.settlement().orElseThrow()).total();
                }
                long elapsed = System.nanoTime() - start;
                long read = memory.getCurrentThreadAllocatedBytes() - bytes;
                assertEquals(10 * samples, total);
                if (pass == 1) System.getLogger("population").log(System.Logger.Level.INFO,
                    "npcs=" + n + " allocatedBytes=" + allocated + " readNs=" + elapsed / samples
                        + " readBytes=" + read / samples);
            }
        }
    }
}
