package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.Set;

/** Detached membership snapshot. The capital belongs to the members. */
public record FactionView(FactionId id, SettlementId capital, Set<SettlementId> members) {
    public FactionView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(capital, "capital");
        members = Set.copyOf(members);
        if (members.size() < 2 || !members.contains(capital)) {
            throw new IllegalArgumentException("Invalid faction membership");
        }
    }
}
