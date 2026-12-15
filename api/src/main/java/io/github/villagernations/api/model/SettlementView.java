package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.Optional;

/** Immutable display data. Only legacy records can lack discovery details. */
public record SettlementView(SettlementId id, String name, Optional<SettlementDetails> details) {
    public SettlementView(SettlementId id, String name) {
        this(id, name, Optional.empty());
    }

    public SettlementView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(details);
        if (name.isBlank()) throw new IllegalArgumentException("Blank settlement name");
    }
}
