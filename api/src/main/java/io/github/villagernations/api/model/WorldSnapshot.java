package io.github.villagernations.api.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Detached server registry. The tick denotes registry initialization in game time. */
public record WorldSnapshot(UUID worldId, long createdAtTick, List<SettlementView> settlements) {
    public WorldSnapshot {
        Objects.requireNonNull(worldId, "worldId");
        if (createdAtTick < 0) throw new IllegalArgumentException("Negative game time");
        settlements = List.copyOf(settlements);
    }
}
