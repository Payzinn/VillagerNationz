package io.github.villagernations.api.model;

import java.util.Objects;

/** Status between distinct settlements. No relationship rules are evaluated here. */
public record DiplomaticRelationView(SettlementId first, SettlementId second, Status status) {
    public enum Status { UNKNOWN, NEUTRAL, FRIENDLY, ALLIED, RIVAL, HOSTILE, AT_WAR }

    public DiplomaticRelationView {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        Objects.requireNonNull(status, "status");
        if (first.equals(second)) throw new IllegalArgumentException("Self relation");
    }
}
