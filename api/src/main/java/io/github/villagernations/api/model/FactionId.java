package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.UUID;

/** Persistent faction identity, independent of names and loaded entities. */
public record FactionId(UUID value) {
    public FactionId {
        Objects.requireNonNull(value, "value");
    }
}
