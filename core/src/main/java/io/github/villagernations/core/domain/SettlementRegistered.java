package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementDetails;
import java.util.Objects;

/** Emitted once after insertion and dirty marking, never during restoration. */
public record SettlementRegistered(SettlementId id, SettlementDetails.Origin origin) {
    public SettlementRegistered {
        Objects.requireNonNull(id);
        Objects.requireNonNull(origin);
    }
}
