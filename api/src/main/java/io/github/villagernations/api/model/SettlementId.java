package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.UUID;

/** Persistent settlement identity, independent of names and loaded entities. */
public record SettlementId(UUID value) {
    public SettlementId {
        Objects.requireNonNull(value, "value");
    }
}
