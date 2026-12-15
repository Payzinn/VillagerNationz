package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.SettlementId;
import java.util.Objects;

/** Emitted once after insertion and dirty marking, never during restoration. */
public record SettlementRegistered(SettlementId id) {
    public SettlementRegistered {
        Objects.requireNonNull(id);
    }
}
