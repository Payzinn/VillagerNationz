package io.github.villagernations.core;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.application.WorldRuntime;
import io.github.villagernations.core.domain.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FactionHistoryTest {
    private List<UUID> transitions(int budget, Boolean enabled) {
        long[] time = {0};
        var history = new ArrayList<UUID>();
        try (var runtime = new WorldRuntime(new InMemoryWorldRepository(), () -> time[0], () -> new UUID(11, 1))) {
            runtime.configureDiplomacy(() -> DiplomacyRules.DEFAULT, () -> 100, event -> history.add(event.eventId()));
            if (enabled != null) runtime.configureFactions(() -> enabled, () -> 75, event -> history.add(event.eventId()));
            for (int i = 0; i < 12; i++) {
                int x = i * 32;
                runtime.observe(new VillageSite(new ChunkKey("minecraft:overworld", x >> 4, 0),
                    "minecraft:village_plains", x, 64, 0)).orElseThrow();
            }
            for (int round = 0; round < 80; round++) {
                time[0] = round * 48000L;
                for (int calls = 0; ; calls++) {
                    int[] remaining = {budget};
                    if (runtime.updateDiplomacy(() -> --remaining[0] > 0) == 0) break;
                    assertTrue(calls < 2000);
                }
            }
            assertEquals(Boolean.TRUE.equals(enabled), runtime.factionStats().sequence() > 0);
        }
        assertEquals(history.size(), new HashSet<>(history).size());
        return history;
    }

    @Test void disabledFactionsPreserveTheOriginalDiplomacySequence() {
        assertEquals(transitions(32, null), transitions(8, false));
    }

    @Test void bothEventStreamsKeepCommitOrderAcrossTickBoundaries() {
        var single = transitions(1, true);
        for (int budget : List.of(8, 32)) {
            var mixed = transitions(budget, true);
            assertEquals(single.size(), mixed.size());
            for (int i = 0; i < mixed.size(); i++) assertEquals(single.get(i), mixed.get(i), "Transition " + i);
        }
    }
}
