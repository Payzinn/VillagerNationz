package io.github.villagernations.core;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.Standing.Status;
import io.github.villagernations.core.domain.Reputation;
import io.github.villagernations.core.domain.Reputation.*;
import io.github.villagernations.core.domain.ReputationRules;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReputationTest {
    private static final ReputationRules RULES = ReputationRules.DEFAULT;
    private static final Pair A = pair(1, 1);
    private final Reputation ledger = new Reputation();
    private long serial;

    private static Pair pair(int player, int village) {
        return new Pair(new PlayerId(new UUID(1, player)), new SettlementId(new UUID(2, village)));
    }

    private int apply(long tick, Cause cause) {
        ledger.apply(new Action(new UUID(0, ++serial), tick, A, cause), tick, RULES, "Village");
        return ledger.view(A, RULES).reputation().points().intValueExact();
    }

    @Test void allEdgesAndCustomThresholds() {
        int[] edges = {-100, -76, -75, -41, -40, -11, -10, 10, 11, 50, 51, 80, 81, 100};
        for (int i = 0; i < edges.length; i++) {
            var status = RULES.status(edges[i]);
            assertEquals(Status.values()[i / 2], status);
            assertEquals(i >= 4, status.tradingAllowed());
        }
        assertEquals(Status.FRIENDLY, ReputationRules.parse("-70,-30,-5,6,40,90", 2, 3).status(6));
        assertThrows(IllegalArgumentException.class, () -> ReputationRules.parse("-70,-30,-5,-5,40,90", 5, 5));
        assertThrows(IllegalArgumentException.class, () -> ReputationRules.parse("-70,-30,2,6,40,90", 5, 5));
    }

    @Test void neverFreeAndNeverExceedsRate() {
        assertThrows(IllegalArgumentException.class, () -> ReputationRules.price(Status.HOSTILE, 5, 64));
        for (var status : Status.values()) {
            if (!status.tradingAllowed()) continue;
            for (int i = 1; i <= 64; i++) {
                int price = ReputationRules.price(status, i, 64);
                assertTrue(price >= 1 && price <= 64);
                assertTrue(Math.abs(price - i) * 100 <= Math.abs(ReputationRules.pricePercent(status)) * i);
            }
        }
        assertEquals(7, ReputationRules.price(Status.RESPECTED, 10, 64));
        assertEquals(25, ReputationRules.price(Status.DISTRUST, 20, 64));
    }

    @Test void sparseAndIndependent() {
        assertEquals(0, ledger.view(A, RULES).reputation().points().intValueExact());
        assertTrue(ledger.snapshot().isEmpty());
        assertEquals(-5, apply(1, Cause.VILLAGER_HURT));
        assertEquals(-30, apply(2, Cause.VILLAGER_KILLED));
        assertEquals(-35, apply(3, Cause.GUARD_HURT));
        assertEquals(-55, apply(4, Cause.GUARD_KILLED));
        assertEquals(-75, apply(5, Cause.GOLEM_KILLED));
        assertEquals(0, ledger.view(pair(2, 1), RULES).reputation().points().intValueExact());
        assertEquals(0, ledger.view(pair(1, 2), RULES).reputation().points().intValueExact());
        assertEquals(-75, apply(500000, Cause.TRADE));
    }

    @Test void boundsAndReconciliationWithoutTrade() {
        for (int i = 0; i < 6; i++) apply(i, Cause.VILLAGER_KILLED);
        assertEquals(-100, apply(7, Cause.TRADE));
        for (int i = 1; i <= 12; i++) assertEquals(-100 + i * 5, apply(i * Reputation.DAY, Cause.EMERALD_BLOCK));
        assertEquals(-39, apply(12 * Reputation.DAY, Cause.TRADE));
        for (int i = 13; i < 20; i++) apply(i * Reputation.DAY, Cause.RAID);
        assertEquals(100, apply(20 * Reputation.DAY, Cause.CURE));
    }

    @Test void eventReplayAndDailyLimitsSurviveReload() {
        var event = new Action(new UUID(3, 4), 1, A, Cause.TRADE);
        assertEquals(1, ledger.apply(event, 1, RULES, "A").orElseThrow().sequence());
        assertTrue(ledger.apply(event, 1, RULES, "A").isEmpty());
        for (int i = 0; i < 10; i++) apply(1, Cause.TRADE);
        assertEquals(6, apply(1, Cause.EMERALD));
        assertEquals(6, apply(1, Cause.EMERALD_BLOCK));
        for (int i = 7; i <= 10; i++) assertEquals(i, apply(1, Cause.EMERALD));
        assertEquals(30, apply(1, Cause.CURE));
        assertEquals(55, apply(1, Cause.RAID));
        var restored = new Reputation();
        restored.restore(ledger.sequence(), ledger.snapshot());
        for (var cause : List.of(Cause.TRADE, Cause.EMERALD, Cause.CURE, Cause.RAID)) {
            assertTrue(restored.apply(new Action(new UUID(3, ++serial), 2, A, cause), 2, RULES, "A").isEmpty());
        }
        assertTrue(restored.apply(event, Reputation.DAY, RULES, "A").isEmpty());
        assertEquals(56, apply(Reputation.DAY, Cause.TRADE));
    }

    @Test void blockRequiresRoomForAllFivePoints() {
        for (int room = 0; room <= 5; room++) {
            var book = new Reputation();
            var initial = new Entry(100 - room, 1, 0, 0, false, false, Set.of(new UUID(1, 1)));
            book.restore(1, Map.of(A, initial));
            var block = new Action(new UUID(2, 1), 2, A, Cause.EMERALD_BLOCK);
            assertEquals(room == 5, book.apply(block, 2, RULES, "A").isPresent());
            if (room < 5) {
                assertEquals(1, book.sequence());
                assertEquals(initial, book.snapshot().get(A));
                var gem = new Action(new UUID(2, 2), 2, A, Cause.EMERALD);
                assertEquals(room > 0, book.apply(gem, 2, RULES, "A").isPresent());
            }
        }
    }

    @Test void smallDailyLimitRejectsBlockWithoutCreatingEntry() {
        var rules = new ReputationRules(RULES.thresholds(), 5, 1);
        assertTrue(ledger.apply(new Action(UUID.randomUUID(), 1, A, Cause.EMERALD_BLOCK), 1, rules, "A").isEmpty());
        assertTrue(ledger.snapshot().isEmpty());
        assertEquals(0, ledger.sequence());
        assertEquals(1, ledger.apply(new Action(UUID.randomUUID(), 1, A, Cause.EMERALD), 1, rules, "A")
            .orElseThrow().after());
    }

    @Test void syntheticProfile() {
        for (int n : List.of(10, 50, 100, 1000)) {
            var book = new Reputation();
            long[] times = new long[10000];
            for (int i = -2000; i < times.length; i++) {
                int j = i + 2000;
                var key = pair(j / n, j % n);
                var action = new Action(new UUID(3, j), j, key, Cause.TRADE);
                long start = System.nanoTime();
                var result = book.apply(action, j, RULES, "A");
                var view = book.view(key, RULES);
                if (i >= 0) times[i] = System.nanoTime() - start;
                assertTrue(result.isPresent());
                assertEquals(1, view.reputation().points().intValueExact());
            }
            Arrays.sort(times);
            assertEquals(12000, book.snapshot().size());
            System.getLogger("reputation").log(System.Logger.Level.INFO,
                "settlements=" + n + " medianNs=" + times[5000] + " p95Ns=" + times[9500]);
        }
    }

    @Test void orderedTraversalPreservesZeroRowsAndDoesNotMutateOlderSnapshots() {
        var order = List.of(pair(7, 9), pair(4, 8), pair(1, 9), pair(3, 9));
        var input = new LinkedHashMap<Pair, Entry>();
        for (var key : order) {
            input.put(key, new Entry(0, 100, 1, 2, true, true, Set.of(new UUID(1, 5)), input.size()));
        }
        ledger.restore(42, input);
        var frozen = ledger.snapshot();
        var action = new Action(new UUID(2, 9), 100, order.get(2), Cause.GUARD_HURT);
        ledger.apply(action, 100, RULES, "Village").orElseThrow();
        var visited = new LinkedHashMap<Pair, Entry>();
        ledger.visit(visited::put);
        assertEquals(order, List.copyOf(visited.keySet()));
        assertEquals(input, frozen);
        assertEquals(4, ledger.size());
        assertEquals(ledger.snapshot(), visited);
        var restored = new Reputation();
        restored.restore(ledger.sequence(), visited);
        assertTrue(restored.apply(action, 100, RULES, "Village").isEmpty());
        assertEquals(2, restored.snapshot().get(action.pair()).remainder());
        assertEquals(43, restored.sequence());
    }
}
