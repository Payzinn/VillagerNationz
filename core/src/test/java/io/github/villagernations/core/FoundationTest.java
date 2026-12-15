package io.github.villagernations.core;

import static org.junit.jupiter.api.Assertions.*;

import io.github.villagernations.api.ApiVersion;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.application.policy.Settings;
import io.github.villagernations.core.domain.DomainError;
import io.github.villagernations.core.validation.RegistryValidation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

class FoundationTest {
    private static final UUID ID = new UUID(1, 2);
    private static final SettlementId A = new SettlementId(ID);
    private static final SettlementId B = new SettlementId(new UUID(3, 4));
    private static final SettlementView VIEW = new SettlementView(A, "First");

    @Test
    void idsAreTypedAndChunksIncludeTheDimension() {
        assertEquals(A, new SettlementId(UUID.fromString(ID.toString())));
        assertNotEquals(A, new PlayerId(ID));
        assertNotEquals(new NpcId(ID), new FactionId(ID));
        assertThrows(NullPointerException.class, () -> new SettlementId(null));
        assertThrows(NullPointerException.class, () -> new PlayerId(null));
        assertThrows(NullPointerException.class, () -> new NpcId(null));
        assertThrows(NullPointerException.class, () -> new FactionId(null));
        var chunk = new ChunkKey("minecraft:overworld", -1, 0);
        assertNotEquals(chunk, new ChunkKey("other:overworld", -1, 0));
        assertNotEquals(chunk, new ChunkKey("minecraft:overworld", 0, -1));
        for (String invalid : List.of("", "overworld", "a:", ":path", "A:b", "a:b:c")) {
            assertThrows(IllegalArgumentException.class, () -> new ChunkKey(invalid, 0, 0));
        }
    }

    @Test
    void snapshotsCopyCollectionsAndConstrainValues() {
        var views = new ArrayList<>(List.of(VIEW));
        var world = new WorldSnapshot(ID, 0, views);
        views.clear();
        assertEquals(List.of(VIEW), world.settlements());
        assertThrows(UnsupportedOperationException.class, world.settlements()::clear);
        var members = new HashSet<>(Set.of(A, B));
        var faction = new FactionView(new FactionId(ID), A, members);
        members.clear();
        assertEquals(2, faction.members().size());
        assertThrows(UnsupportedOperationException.class, faction.members()::clear);
        assertThrows(IllegalArgumentException.class, () -> new FactionView(new FactionId(ID), A, Set.of(B)));
        assertThrows(IllegalArgumentException.class, () -> new SettlementView(A, " "));
        assertThrows(IllegalArgumentException.class, () -> new WorldSnapshot(ID, -1, views));
        assertThrows(IllegalArgumentException.class, () -> new DiplomaticRelationView(A, A,
            DiplomaticRelationView.Status.UNKNOWN));
        assertThrows(IllegalArgumentException.class, () -> new ReputationView(A, new PlayerId(ID),
            new BigDecimal("-100.01")));
    }

    @Test
    void queriesAreDetachedAndInvalidChangesAreRejectedAtomically() {
        var repo = new InMemoryWorldRepository();
        repo.save(new WorldSnapshot(ID, 10, List.of(VIEW)));
        try (var runtime = new WorldRuntime(repo, () -> 20, () -> ID)) {
            var api = runtime.queries();
            assertEquals(ApiVersion.CURRENT, api.version());
            assertEquals(VIEW, api.settlement(A).orElseThrow());
            assertTrue(api.settlement(B).isEmpty());
            assertFalse(api instanceof AutoCloseable);
            var before = api.snapshot();
            var invalid = new WorldSnapshot(ID, 10, List.of(VIEW, new SettlementView(A, "Second")));
            assertEquals(DomainError.DUPLICATE_SETTLEMENT_ID, RegistryValidation.check(invalid).orElseThrow());
            assertThrows(IllegalArgumentException.class, () -> repo.save(invalid));
            assertEquals(before, api.snapshot());
            assertTrue(runtime.validate().isEmpty());
            assertEquals(1, repo.writes);
        }
    }

    @Test
    void seededSessionsAreReproducibleAndIndependentAcrossRestarts() {
        var first = new InMemoryWorldRepository();
        var second = new InMemoryWorldRepository();
        try (var a = new WorldRuntime(first, () -> 42, WorldRuntime.randomIds(new Random(5)));
             var b = new WorldRuntime(second, () -> 42, WorldRuntime.randomIds(new Random(5)))) {
            var queries = a.queries();
            var original = queries.snapshot();
            assertEquals(original, b.queries().snapshot());
            assertEquals(42, original.createdAtTick());
            assertEquals(4, original.worldId().version());
            assertTrue(a.toggleDebug());
            assertFalse(b.debugEnabled());
            second.save(new WorldSnapshot(ID, 0, List.of(VIEW)));
            assertTrue(queries.settlement(A).isEmpty());
            assertTrue(b.queries().settlement(A).isPresent());
            var failure = assertThrows(CompletionException.class,
                () -> CompletableFuture.supplyAsync(queries::snapshot).join());
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            a.close();
            a.close();
            assertThrows(IllegalStateException.class, queries::snapshot);
            try (var restart = new WorldRuntime(first, () -> fail("clock read"), () -> fail("ID generated"))) {
                assertEquals(original, restart.queries().snapshot());
                assertFalse(restart.debugEnabled());
                assertEquals(1, first.writes);
            }
        }
    }

    @Test
    void configScopesDefaultsAndPermissionBoundaries() {
        assertEquals(Settings.Scope.CLIENT, Settings.Client.DEFAULT.scope());
        assertFalse(Settings.Client.DEFAULT.logDiagnostics());
        assertEquals(Settings.Scope.SERVER, Settings.Server.DEFAULT.scope());
        assertFalse(Settings.Server.DEFAULT.allowsDiagnostics(required -> 1 >= required));
        assertTrue(Settings.Server.DEFAULT.allowsDiagnostics(required -> 2 >= required));
        assertFalse(new Settings.Server(4).allowsDiagnostics(required -> 3 >= required));
        assertTrue(new Settings.Server(4).allowsDiagnostics(required -> 4 >= required));
        assertThrows(IllegalArgumentException.class, () -> new Settings.Server(1));
        assertThrows(IllegalArgumentException.class, () -> new Settings.Server(5));
    }
}
