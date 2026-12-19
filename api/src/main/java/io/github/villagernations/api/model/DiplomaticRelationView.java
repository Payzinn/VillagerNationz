package io.github.villagernations.api.model;

import java.util.Objects;

/** Status between distinct settlements. No relationship rules are evaluated here. */
public record DiplomaticRelationView(SettlementId first, SettlementId second, Status status, int score) {
    public DiplomaticRelationView(SettlementId first, SettlementId second, Status status) {
        this(first, second, status, 0);
    }

    public enum Status { UNKNOWN, NEUTRAL, FRIENDLY, ALLIED, RIVAL, HOSTILE, AT_WAR }

    public DiplomaticRelationView {
        if (score < -100 || score > 100 || status == Status.UNKNOWN && score != 0) {
            throw new IllegalArgumentException("Invalid diplomatic score");
        }
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        Objects.requireNonNull(status, "status");
        if (first.equals(second)) throw new IllegalArgumentException("Self relation");
    }
}
