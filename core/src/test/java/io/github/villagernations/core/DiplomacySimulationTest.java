package io.github.villagernations.core;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.DiplomaticRelationView.Status;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiplomacySimulationTest {
    private record Run(Diplomacy.Totals totals, Map<Status, Integer> statuses, long digest, int maxSteps) {}

    private static Run simulate(long seed, boolean single) {
        long[] time = {0};
        var ids = new ArrayList<SettlementId>();
        var status = new EnumMap<Status, Integer>(Status.class);
        for (var s : Status.values()) status.put(s, 0);
        long[] digest = {0};
        var events = new HashSet<UUID>();
        try (var r = new WorldRuntime(new InMemoryWorldRepository(), () -> time[0], () -> new UUID(seed, 1))) {
            r.configureDiplomacy(() -> DiplomacyRules.DEFAULT, () -> 100, event -> {
                assertTrue(events.add(event.eventId()));
                assertEquals(events.size(), event.sequence());
                digest[0] = 31 * digest[0] + event.kind().ordinal() + event.tick()
                    + event.first().value().hashCode() * 37L + event.second().value().hashCode();
            });
            for (int i = 0; i < 24; i++) {
                int x = i % 6 * 256, z = i / 6 * 256;
                var chunk = new ChunkKey("minecraft:overworld", x >> 4, z >> 4);
                var id = r.observe(new VillageSite(chunk, "minecraft:village_plains", x, 64, z)).orElseThrow().id();
                ids.add(id);
                var npc = new UUID(seed, i);
                r.populationStore().join(npc, Optional.empty(), Optional.of(id));
                r.populationStore().leave(npc, NpcView.Presence.UNLOADED, 0);
            }
            int peak = 0;
            for (int day = 0; day <= 1000; day += 2) {
                time[0] = day * Reputation.DAY;
                int steps = 0, n;
                while ((n = r.updateDiplomacy(() -> !single)) != 0) {
                    assertTrue(n <= (single ? 1 : Diplomacy.BATCH));
                    steps += n;
                    assertTrue(steps < 10000, "Queue did not drain");
                }
                peak = Math.max(peak, steps);
                var stats = r.diplomacyStats();
                assertEquals(ids.size(), stats.queued());
                assertEquals(time[0] + DiplomacyRules.DEFAULT.interval(), stats.next());
                assertFalse(stats.aligning());
            }
            for (int i = 0; i < ids.size(); i++) {
                var a = ids.get(i);
                assertTrue(r.queries().allies(a).size() <= Diplomacy.ALLY_LIMIT);
                for (int j = i + 1; j < ids.size(); j++) {
                    var b = ids.get(j);
                    var link = r.queries().relation(a, b).orElseThrow();
                    status.merge(link.status(), 1, Integer::sum);
                    digest[0] = 31 * digest[0] + link.score();
                    assertEquals(link.status() == Status.ALLIED, r.queries().allies(b).contains(a));
                }
            }
            var totals = r.diplomacyStats().totals();
            assertEquals(totals.sequence(), events.size());
            assertEquals(276 - status.get(Status.UNKNOWN), totals.contacts());
            assertEquals(totals.formed() - totals.broken(), status.get(Status.ALLIED).longValue());
            assertEquals(0, status.get(Status.AT_WAR));
            return new Run(totals, status, digest[0], peak);
        }
    }

    @Test void thousandDaysReplayWithoutPlayers() {
        var fingerprints = new HashSet<Long>();
        for (long seed : new long[]{7, 1701, 271828}) {
            var result = simulate(seed, false);
            assertEquals(result, simulate(seed, true));
            fingerprints.add(result.digest());
            System.getLogger(getClass().getName()).log(System.Logger.Level.INFO, "seed=" + seed + " " + result);
        }
        assertEquals(3, fingerprints.size());
    }
}
