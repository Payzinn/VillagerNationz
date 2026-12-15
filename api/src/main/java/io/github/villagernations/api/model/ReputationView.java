package io.github.villagernations.api.model;

import java.math.BigDecimal;
import java.util.Objects;

/** Exact reputation for one player in one settlement, in points. */
public record ReputationView(SettlementId settlement, PlayerId player, BigDecimal points) {
    public ReputationView {
        Objects.requireNonNull(settlement, "settlement");
        Objects.requireNonNull(player, "player");
        if (points.abs().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("Reputation outside [-100, 100]");
        }
        points = points.stripTrailingZeros();
    }
}
