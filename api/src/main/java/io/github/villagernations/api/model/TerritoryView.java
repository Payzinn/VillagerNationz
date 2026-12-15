package io.github.villagernations.api.model;

import java.util.Objects;

/** A claimed chunk. Unclaimed chunks have no such record. */
public record TerritoryView(ChunkKey chunk, SettlementId owner) {
    public TerritoryView {
        Objects.requireNonNull(chunk, "chunk");
        Objects.requireNonNull(owner, "owner");
    }
}
