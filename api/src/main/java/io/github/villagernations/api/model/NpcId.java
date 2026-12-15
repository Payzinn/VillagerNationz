package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.UUID;

/** Persistent NPC identity, independent of names and loaded entities. */
public record NpcId(UUID value) {
    public NpcId {
        Objects.requireNonNull(value, "value");
    }
}
