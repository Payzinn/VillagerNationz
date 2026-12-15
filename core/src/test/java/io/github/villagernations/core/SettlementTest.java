package io.github.villagernations.core;

import static org.junit.jupiter.api.Assertions.*;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class SettlementTest {
    private static final UUID WORLD = new UUID(1, 2);

    private static VillageSite site(int i, String dimension) {
        return new VillageSite(new ChunkKey(dimension, i, 0), "test:village", i * 16 - 1, 70, 0);
    }

    @Test
    void registrationCommitsBeforeNotificationAndNeverReplays() {
        var repo = new InMemoryWorldRepository();
        var events = new ArrayList<SettlementRegistered>();
        var a = site(0, "test:main");
        var b = site(1, "test:main");
        var c = site(0, "test:other");
        WorldSnapshot saved;
        try (var runtime = new WorldRuntime(repo, () -> 45, () -> WORLD, event -> {
            assertTrue(repo.registry().orElseThrow().find(event.id()).isPresent());
            assertEquals(events.size() + 2, repo.writes);
            events.add(event);
        })) {
            var api = runtime.queries();
            var before = api.snapshot();
            var first = runtime.observe(a).orElseThrow();
            var second = runtime.observe(b).orElseThrow();
            var third = runtime.observe(c).orElseThrow();
            assertTrue(before.settlements().isEmpty());
            assertEquals(3, runtime.settlementCount());
            assertEquals(List.of(second, third), runtime.settlements(1, 3));
            assertThrows(UnsupportedOperationException.class, runtime.settlements(0, 1)::clear);
            assertEquals(first.id(), events.get(0).id());
            assertEquals(3, Set.of(first.id(), second.id(), third.id()).size());
            assertNotEquals(first.details().get().rgb(), second.details().get().rgb());
            assertEquals(45, first.details().get().foundedAtTick());
            var local = api.centeredIn(new ChunkKey("test:main", -1, 0));
            assertEquals(List.of(first), local);
            assertThrows(UnsupportedOperationException.class, local::clear);
            assertTrue(runtime.observe(new VillageSite(a.start(), a.structure(), 80, 90, 12)).isEmpty());
            saved = api.snapshot();
        }
        var copy = new InMemoryWorldRepository();
        copy.save(saved);
        try (var restart = new WorldRuntime(copy, () -> 90, () -> WORLD, events::add)) {
            for (var site : List.of(c, b, a)) assertTrue(restart.observe(site).isEmpty());
            assertEquals(saved, restart.queries().snapshot());
            assertEquals(3, events.size());
            assertEquals(1, copy.writes);
        }
        var reversed = new SettlementRegistry(new WorldSnapshot(WORLD, 0, List.of()));
        var other = new SettlementRegistry(new WorldSnapshot(new UUID(3, 4), 0, List.of()));
        reversed.register(b, 45);
        var id = reversed.register(a, 45).orElseThrow().id();
        assertEquals(events.get(0).id(), id);
        assertNotEquals(id, other.register(a, 45).orElseThrow().id());
    }

    @Test
    void allConditionsMustHoldContinuously() {
        assertTrue(VillageSite.eligible(3, 3, true, false, 3));
        assertFalse(VillageSite.eligible(2, 3, true, false, 3));
        assertFalse(VillageSite.eligible(3, 2, true, false, 3));
        assertFalse(VillageSite.eligible(3, 3, false, false, 3));
        assertFalse(VillageSite.eligible(3, 3, true, true, 3));
        assertFalse(VillageSite.eligible(3, 3, true, false, 2));
    }

    @Test
    void measureIndexedAndLinearReadsWithIdenticalResults() {
        for (int n : List.of(10, 100, 1000, 10000)) {
            var repo = new InMemoryWorldRepository();
            try (var runtime = new WorldRuntime(repo, () -> 1, () -> WORLD)) {
                long start = System.nanoTime();
                for (int i = 0; i < n; i++) runtime.observe(site(i, "test:main")).orElseThrow();
                long insert = System.nanoTime() - start;
                var api = runtime.queries();
                var rows = api.snapshot().settlements();
                assertEquals(n, rows.stream().map(SettlementView::name).distinct().count());
                var chunks = rows.stream().map(row -> row.details().orElseThrow().centerChunk()).toList();
                int samples = 10000;
                for (int pass = 0; pass < 2; pass++) {
                    int hits = 0;
                    start = System.nanoTime();
                    for (int i = 0; i < samples; i++) {
                        var id = rows.get(i % n).id();
                        if (rows.stream().anyMatch(row -> row.id().equals(id))) hits++;
                    }
                    long linear = System.nanoTime() - start;
                    start = System.nanoTime();
                    for (int i = 0; i < samples; i++) {
                        var row = rows.get(i % n);
                        if (api.settlement(row.id()).orElseThrow().equals(row)) hits++;
                    }
                    long byId = System.nanoTime() - start;
                    start = System.nanoTime();
                    for (int i = 0; i < samples; i++) {
                        if (api.centeredIn(chunks.get(i % n)).get(0).equals(rows.get(i % n))) hits++;
                    }
                    long byChunk = System.nanoTime() - start;
                    assertEquals(3 * samples, hits);
                    if (pass == 1) System.getLogger("registry").log(System.Logger.Level.INFO,
                        "size=" + n + " insertNs=" + insert + " linearNs/op=" + linear / samples
                            + " idNs/op=" + byId / samples + " chunkNs/op=" + byChunk / samples);
                }
            }
        }
    }
}
