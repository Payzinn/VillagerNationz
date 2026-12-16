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

    private static SettlementView centered(int id, ChunkKey start) {
        return new SettlementView(new SettlementId(new UUID(0, id)), "Site" + id,
            Optional.of(new SettlementDetails(start, "test:site", 8, 64, 8, 0, 0, id)));
    }

    private static Function<ChunkKey, Optional<Territories.Evidence>> signs(ChunkKey... keys) {
        var known = Set.of(keys);
        return k -> Optional.of(new Territories.Evidence(0, known.contains(k)));
    }

    @Test void alternativeRanksEvidenceThenDistanceThenCoordinatesAndGrowsFromFirstClaim() {
        var center = key(0, 0);
        var first = village(1, center);
        var late = centered(2, key(1, 0));
        var rows = world(List.of(late, first));
        var t = new SettlementRegistry(rows).territories();
        assertEquals(1, t.tick(0, 0, 200, true, id -> PARTIAL, ABSENT, () -> false));
        var west = key(-1, 0);
        var north = key(0, -1);
        var diagonal = key(-1, -1);
        t.tick(1, 0, 200, true, id -> UNLOADED, signs(north, west, diagonal), () -> true);
        assertEquals(List.of(west, diagonal, north), t.land(late.id()));
        assertEquals(List.of(center), t.land(first.id()));
        for (int i = 1; i <= 5; i++) {
            t.tick(1 + 200L * i, 0, 200, true, id -> id.equals(first.id()) ? PARTIAL : UNLOADED,
                signs(), () -> true);
            assertEquals(3 + i, t.land(late.id()).size());
            assertTrue(t.valid());
        }
        var restored = new SettlementRegistry(rows, Map.of(first.id(), t.save(first.id()),
            late.id(), t.save(late.id()))).territories();
        assertEquals(t.land(late.id()), restored.land(late.id()));
        assertTrue(restored.valid());
        assertEquals(first.id(), restored.owner(center).orElseThrow().owner());
    }

    @Test void structureStartIsFallbackOnlyWithinSurveyAndAfterLandmarks() {
        var a = village(1, key(0, 0));
        var b = centered(2, key(1, 0));
        var rows = world(List.of(a, b));
        var t = new SettlementRegistry(rows).territories();
        run(t, 0, PARTIAL);
        assertEquals(List.of(key(1, 0)), t.land(b.id()));
        var other = new SettlementRegistry(rows).territories();
        other.tick(0, 0, 200, false, id -> PARTIAL, ABSENT, () -> false);
        other.tick(1, 0, 200, false, id -> PARTIAL, signs(key(-1, -1)), () -> true);
        assertEquals(List.of(key(-1, -1)), other.land(b.id()));
    }

    @Test void competingAlternativesRespectPendingCentersAndStableOrder() {
        var owner = village(1, key(0, 0));
        var a = centered(2, key(-3, 0));
        var b = centered(3, key(3, 0));
        var reserved = village(4, key(-1, 0));
        var target = key(1, 0);
        for (var order : List.of(List.of(owner, a, b, reserved), List.of(reserved, b, a, owner))) {
            var t = new SettlementRegistry(world(order)).territories();
            t.tick(0, 0, 200, true, id -> PARTIAL, ABSENT, () -> false);
            t.tick(1, 0, 200, true, id -> PARTIAL, signs(target, key(-1, 0)), () -> true);
            assertEquals(List.of(target), t.land(a.id()));
            assertEquals(List.of(key(-1, 0)), t.land(reserved.id()));
            assertTrue(t.land(b.id()).isEmpty());
            assertTrue(t.valid());
        }
    }

    @Test void fullSurveyWaitsUntilScheduledRetryEvenWithGrowthDisabled() {
        var rows = new ArrayList<SettlementView>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) rows.add(village(rows.size() + 1, key(x, z)));
        }
        var late = centered(10, key(4, 0));
        rows.add(late);
        var t = new SettlementRegistry(world(rows)).territories();
        var freeLater = key(-1, -1);
        var former = rows.get(0).id();
        assertEquals(8, t.tick(0, 0, 200, false, id -> PARTIAL, ABSENT, () -> true));
        assertEquals(2, t.tick(1, 0, 200, false, id -> PARTIAL, signs(freeLater), () -> true));
        assertTrue(t.land(late.id()).isEmpty());
        assertEquals(0, t.tick(199, 0, 200, false, id -> PARTIAL, k -> fail("Early survey"), () -> true));
        var dead = new PopulationView(0, 0, 0, 0, OptionalLong.of(2), true);
        t.tick(200, 0, 200, false, id -> id.equals(former) ? dead : PARTIAL, ABSENT, () -> true);
        assertTrue(t.owner(freeLater).isEmpty());
        t.tick(201, 0, 200, false, id -> PARTIAL, ABSENT, () -> true);
        assertEquals(List.of(freeLater), t.land(late.id()));
        assertTrue(t.valid());
    }

    @Test void waitingVillageResurveysButDoesNotClaimUnrelatedOrRemoteLand() {
        var a = village(1, key(0, 0));
        var b = centered(2, key(2, 0));
        var t = new SettlementRegistry(world(List.of(a, b))).territories();
        t.tick(0, 0, 200, false, id -> PARTIAL, signs(key(2, 0)), () -> true);
        assertTrue(t.land(b.id()).isEmpty());
        t = new SettlementRegistry(world(List.of(a, b)), Map.of(
            a.id(), t.save(a.id()), b.id(), t.save(b.id()))).territories();
        assertEquals(200, t.save(b.id()).due());
        t.tick(200, 0, 200, false, id -> PARTIAL, signs(key(1, 1)), () -> true);
        assertEquals(List.of(key(1, 1)), t.land(b.id()));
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
            a.id(), new Territories.Saved(10, true, sites, List.of(key(2, 0))))));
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
