package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Detached logical identity and latest known physical representation. */
public record NpcView(NpcId id, UUID entityId, Optional<SettlementId> settlement, Form form, Presence presence) {
    public enum Form { VILLAGER, ZOMBIE_VILLAGER, GUARD, IRON_GOLEM }
    public enum Presence { LOADED, UNLOADED, UNKNOWN, DECEASED }

    public NpcView {
        Objects.requireNonNull(id);
        Objects.requireNonNull(entityId);
        Objects.requireNonNull(settlement);
        Objects.requireNonNull(form);
        Objects.requireNonNull(presence);
    }
}
