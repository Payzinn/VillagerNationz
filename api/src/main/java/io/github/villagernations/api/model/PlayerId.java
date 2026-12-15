package io.github.villagernations.api.model;

import java.util.Objects;
import java.util.UUID;

/** Persistent player identity, independent of names and loaded entities. */
public record PlayerId(UUID value) {
    public PlayerId {
        Objects.requireNonNull(value, "value");
    }
}
