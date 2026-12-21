package io.github.villagernations.core;

import io.github.villagernations.api.VillagerNationsApi;
import io.github.villagernations.core.application.WorldRuntime;
import java.lang.reflect.Modifier;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionReleaseTest {
    @Test void retainedQueriesLoseAllSessionReferencesOnClose() throws IllegalAccessException {
        var retained = new ArrayList<VillagerNationsApi>();
        for (int i = 0; i < 32; i++) {
            var store = new InMemoryWorldRepository();
            try (var runtime = new WorldRuntime(store, () -> store.writes, UUID::randomUUID)) {
                runtime.onAlignment(player -> store.markChanged());
                var api = runtime.queries();
                assertEquals(runtime.worldId(), api.snapshot().worldId());
                retained.add(api);
            }
        }
        for (var api : retained) {
            assertThrows(IllegalStateException.class, api::snapshot);
            for (var field : api.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                assertTrue(field.trySetAccessible());
                assertNull(field.get(api), field.getName());
            }
        }
    }
}
