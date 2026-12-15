package io.github.villagernations.api.model;

import java.util.Objects;

/** Immutable identity and display name. Names are not lookup keys. */
public record SettlementView(SettlementId id, String name) {
    public SettlementView {
        Objects.requireNonNull(id, "id");
        if (name.isBlank()) throw new IllegalArgumentException("Blank settlement name");
    }
}
