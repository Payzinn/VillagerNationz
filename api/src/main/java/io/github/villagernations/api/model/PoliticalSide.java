package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.UUID;

/** Disjoint identities for a sovereign settlement and a faction, even for equal UUIDs. */
public record PoliticalSide(boolean faction, UUID id) implements Comparable<PoliticalSide> {
    public PoliticalSide { Objects.requireNonNull(id); }
    public static PoliticalSide of(SettlementId id) { return new PoliticalSide(false, id.value()); }
    public static PoliticalSide of(FactionId id) { return new PoliticalSide(true, id.value()); }

    @Override public int compareTo(PoliticalSide other) {
        return faction == other.faction ? id.compareTo(other.id) : Boolean.compare(faction, other.faction);
    }
}
