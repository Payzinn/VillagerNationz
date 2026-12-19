package io.github.villagernations.core;

import static org.junit.jupiter.api.Assertions.*;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.NpcView.*;
import io.github.villagernations.core.domain.Population;
import java.util.*;
import org.junit.jupiter.api.Test;

class DefenderTest {
    private final UUID world = UUID.randomUUID();
    private final SettlementId village = new SettlementId(UUID.randomUUID());
    private final SettlementId other = new SettlementId(UUID.randomUUID());
    private final Population population = new Population(world, id -> true, () -> {});

    @Test void guardRetainsLogicalIdentityAndHomeAcrossTravelAndInfection() {
        var villager = UUID.randomUUID();
        var original = population.join(villager, Optional.empty(), Optional.of(village)).orElseThrow();
        var guard = UUID.randomUUID();
        population.leave(villager, Presence.UNKNOWN, 2);
        var defender = population.convert(villager, guard, Form.GUARD).orElseThrow();
        assertEquals(original.id(), defender.id());
        assertTrue(population.convert(villager, guard, Form.GUARD).isEmpty());
        assertTrue(population.join(villager, Optional.of(original.id()), Optional.of(other)).isEmpty());
        assertEquals(1, population.census(village).guards());
        assertEquals(1, population.census(village).total());
        population.leave(guard, Presence.UNLOADED, 4);
        var restored = new Population(world, id -> true, () -> {});
        population.snapshot().forEach(restored::restore);
        var arrived = restored.join(guard, Optional.of(original.id()), Optional.of(other), Form.GUARD).orElseThrow();
        assertEquals(defender, arrived);
        assertEquals(0, restored.census(other).total());
        var zombie = UUID.randomUUID();
        restored.convert(guard, zombie, Form.ZOMBIE_VILLAGER).orElseThrow();
        assertEquals(1, restored.census(village).converted());
        assertEquals(0, restored.census(village).guards());
        assertEquals(original.id(), restored.convert(zombie, UUID.randomUUID(), Form.VILLAGER).orElseThrow().id());
        assertEquals(List.of(original.id()), restored.members(village));
    }

    @Test void golemCannotFoundReviveOrPostponeAbandonment() {
        var golem = UUID.randomUUID();
        var owner = Optional.of(village);
        population.join(golem, Optional.empty(), owner, Form.IRON_GOLEM).orElseThrow();
        var people = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        for (var id : people.subList(0, 2)) population.join(id, Optional.empty(), owner);
        assertThrows(IllegalArgumentException.class, () -> population.trackFromFounding(village));
        population.join(people.get(2), Optional.empty(), owner);
        population.trackFromFounding(village);
        assertEquals(3, population.members(village).size());
        for (var id : people) population.leave(id, Presence.DECEASED, 5);
        population.leave(golem, Presence.UNLOADED, 7);
        population.join(golem, Optional.empty(), Optional.of(other), Form.IRON_GOLEM);
        assertEquals(1, population.census(village).golems());
        assertEquals(0, population.census(village).total());
        population.leave(golem, Presence.DECEASED, 10);
        assertEquals(0, population.census(village).golems());
        assertEquals(5, population.census(village).emptySince().orElseThrow());
    }
}
