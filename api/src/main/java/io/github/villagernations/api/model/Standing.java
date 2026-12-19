package io.github.villagernations.api.model;

import java.util.Objects;

/** Immutable points and the status assigned by the current server policy. */
public record Standing(ReputationView reputation, Status status) {
    public enum Status {
        SWORN_ENEMY, HOSTILE, DISTRUST, NEUTRAL, FRIENDLY, TRUSTED, RESPECTED;

        public boolean hostile() { return this == SWORN_ENEMY || this == HOSTILE; }
        public boolean tradingAllowed() { return !hostile(); }
    }

    public Standing {
        Objects.requireNonNull(reputation);
        Objects.requireNonNull(status);
    }
}
