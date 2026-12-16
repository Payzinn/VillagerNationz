package io.github.villagernations.core;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.SettlementRegistry;
import io.github.villagernations.core.domain.Territories;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerritoriesTest {
    private static final String WORLD = "test:world";
    private static final PopulationView UNLOADED = new PopulationView(0, 300, 0, 0, OptionalLong.empty());
    private static final PopulationView PARTIAL = new PopulationView(0, 0, 0, 0, OptionalLong.empty());
    private static final Function<ChunkKey, Optional<Territories.Evidence>> ABSENT = k -> Optional.empty();

    private static ChunkKey key(int x, int z) { return new ChunkKey(WORLD, x, z); }

    private static SettlementView village(int id, ChunkKey key) {
        return new SettlementView(new SettlementId(new UUID(0, id)), "Site" + id,
            Optional.of(new SettlementDetails(key, "test:site", key.chunkX() * 16, 64, key.chunkZ() * 16,
                0, 0, id, SettlementDetails.Origin.ARTIFICIAL)));
    }

    private static WorldSnapshot world(List<SettlementView> rows) {
        return new WorldSnapshot(new UUID(0, 1), 0, rows);
    }

    private static void run(Territories t, long now, PopulationView p) {
        t.tick(now, 10, 1, true, id -> p, ABSENT, () -> true);
        assertTrue(t.valid());
    }

    @Test void competingClaimsFollowUuidEvenWhenSplitAcrossTicks() {
        var west = village(1, key(-1, 0));
        var east = village(2, key(1, 0));
        var contested = key(0, 0);
        for (var order : List.of(List.of(west, east), List.of(east, west))) {
            var t = new SettlementRegistry(world(order)).territories();
            run(t, 0, UNLOADED);
            for (int i = 1; i <= 2; i++) {
                assertEquals(1, t.tick(i, 10, 20, true, id -> UNLOADED,
                    k -> Optional.of(new Territories.Evidence(0, k.equals(contested))), () -> false));
            }
            assertEquals(west.id(), t.owner(contested).orElseThrow().owner());
            assertFalse(t.land(east.id()).contains(contested));
            assertTrue(t.valid());
        }
    }

    @Test void connectedInitialFootprintExcludesDiagonalAndSeparatesDimensions() {
        var a = village(1, key(-1, 0));
        var b = village(2, new ChunkKey("test:other", -1, 0));
        var t = new SettlementRegistry(world(List.of(a, b))).territories();
        t.tick(0, 0, 10, false, id -> PARTIAL, k -> Optional.of(new Territories.Evidence(
            k.equals(key(-2, 0)) ? 3 : 0, k.equals(key(0, 1)))), () -> true);
        assertEquals(List.of(key(-1, 0), key(-2, 0)), t.land(a.id()));
        assertEquals(b.id(), t.owner(new ChunkKey("test:other", -1, 0)).orElseThrow().owner());
        assertTrue(t.owner(key(0, 1)).isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> t.land(a.id()).clear());
        assertTrue(t.valid());
    }

    @Test void noCatchUpAndHardCap() {
        var v = village(1, key(0, 0));
        var t = new SettlementRegistry(world(List.of(v))).territories();
        for (int i = 1; i <= 70; i++) {
            run(t, i * 100L, UNLOADED);
            run(t, i * 100L, UNLOADED);
            assertEquals(Math.min(i, 64), t.land(v.id()).size());
        }
    }

    @Test void releaseRequiresProvenDeathAndGraceEvenWhenExpansionDisabled() {
        var v = village(1, key(0, 0));
        var t = new SettlementRegistry(world(List.of(v))).territories();
        run(t, 0, UNLOADED);
        run(t, 100, PARTIAL);
        assertEquals(1, t.land(v.id()).size());
        var dead = new PopulationView(0, 0, 0, 0, OptionalLong.of(101), true);
        run(t, 110, dead);
        assertEquals(1, t.land(v.id()).size());
        t.tick(111, 10, 1, false, id -> dead, ABSENT, () -> true);
        assertTrue(t.land(v.id()).isEmpty() && t.owner(key(0, 0)).isEmpty() && t.valid());
    }

    @Test void rejectsDisconnectedAndDuplicateOwnershipOnRestore() {
        var a = village(1, key(0, 0));
        var b = village(2, key(1, 0));
        var rows = world(List.of(a, b));
        var sites = Collections.nCopies(9, 0);
        assertThrows(IllegalArgumentException.class, () -> new SettlementRegistry(rows, Map.of(
            a.id(), new Territories.Saved(10, true, sites, List.of(key(0, 0), key(1, 1))))));
        assertThrows(IllegalArgumentException.class, () -> new SettlementRegistry(rows, Map.of(
            a.id(), new Territories.Saved(10, true, sites, List.of(key(0, 0), key(1, 0))),
            b.id(), new Territories.Saved(10, true, sites, List.of(key(1, 0))))));
    }

    @Test void boundedBacklogAndLoadProfile() {
        for (int size : new int[]{10, 50, 100, 1000}) {
            var rows = new ArrayList<SettlementView>();
            for (int i = 0; i < size; i++) rows.add(village(i, key(i * 32, 0)));
            var t = new SettlementRegistry(world(rows)).territories();
            var samples = new ArrayList<Long>();
            for (int round = 0; round < 66; round++) {
                int count = 0;
                for (int batch = 0; batch < (size + Territories.BATCH - 1) / Territories.BATCH; batch++) {
                    long start = System.nanoTime();
                    int work = t.tick(round * 256L + batch, 10, 256, true, id -> UNLOADED, ABSENT, () -> true);
                    if (round >= 8) samples.add(System.nanoTime() - start);
                    assertTrue(work > 0 && work <= Territories.BATCH);
                    count += work;
                }
                assertEquals(size, count);
            }
            assertTrue(t.valid());
            for (var v : rows) assertEquals(64, t.land(v.id()).size());
            samples.sort(null);
            System.getLogger("territory").log(System.Logger.Level.INFO,
                "territoryProfile n=" + size + " batches=" + samples.size() + " medianNs=" + samples.get(samples.size()/2)
                + " p95Ns=" + samples.get(samples.size()*95/100));
        }
    }
}
