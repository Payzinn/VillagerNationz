package io.github.villagernations.core;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GuardSchedulingTest {
    private static final class Observer implements GuardEvents.Witness {
        final Set<NpcId> checked = new HashSet<>();
        public boolean present(NpcView row, String dimension) {
            assertTrue(checked.add(row.id()), "Duplicate review in one tick");
            return true;
        }
        public boolean online(PlayerId player, String dimension) { return true; }
    }

    @Test void bothQueuesAdvanceWithOneSlot() { compete(1); }
    @Test void bothQueuesAdvanceWithShortSlices() { compete(8); }
    @Test void guardReviewsUseAtMostHalfTheSharedBudget() { compete(32); }

    private void compete(int budget) {
        long[] time = {1};
        var store = new InMemoryWorldRepository();
        try (var runtime = new WorldRuntime(store, () -> time[0], () -> new UUID(12, 3))) {
            var witness = new Observer();
            var guards = runtime.configureGuards(() -> true, () -> 200, witness, event -> {});
            for (int i = 0; i < 256; i++) {
                var chunk = new ChunkKey("minecraft:overworld", i, 0);
                var site = runtime.observe(new VillageSite(chunk, "test:village", i * 16, 70, 2)).orElseThrow().id();
                var pair = new ArrayList<NpcId>();
                for (int j = 0; j < 2; j++) {
                    var id = runtime.populationStore().join(new UUID(90 + i, j), Optional.empty(),
                        Optional.of(site), NpcView.Form.GUARD).orElseThrow().id();
                    pair.add(id);
                    guards.confirm(id);
                }
                witness.checked.clear();
                var request = new GuardBook.Request(guards.nextKey(), site, pair, false, Optional.empty(), 5000);
                assertEquals(GuardEvents.Result.RESERVED, guards.reserve(request));
                witness.checked.clear();
                assertEquals(GuardEvents.Result.STARTED, guards.start(request.key()));
            }
            var graph = store.registry().orElseThrow().diplomacy();
            int reviews = 0;
            int politics = 0;
            int lastReview = -1;
            int lastPolitics = -1;
            for (int i = 0; i < 12; i++) {
                time[0] = 21 + i;
                assertTrue(graph.ready(time[0]));
                witness.checked.clear();
                int[] remaining = {budget};
                int total = runtime.updateDiplomacy(() -> --remaining[0] > 0);
                int groups = witness.checked.size() / 2;
                assertEquals(2 * groups, witness.checked.size());
                assertTrue(groups <= 16 && groups <= total);
                assertEquals(budget, total);
                if (budget == 32) assertEquals(16, groups);
                if (groups > 0) lastReview = i;
                if (total > groups) lastPolitics = i;
                assertTrue(i - lastReview <= 1 && i - lastPolitics <= 1, "Consecutive ticks denied");
                assertEquals(lastReview, guards.stats().maxReviewDelay());
                assertEquals(0, guards.stats().maxDelay());
                reviews += groups;
                politics += total - groups;
            }
            assertTrue(reviews > 0, "Review queue stalled");
            assertTrue(politics > 0, "Ready diplomacy starved for the full window");
            assertTrue(runtime.diplomacyStats().totals().contacts() > 0);
        }
    }
}
