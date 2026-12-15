package io.github.villagernations.core.port;

import io.github.villagernations.api.model.WorldSnapshot;
import java.util.Optional;

/** One server's authoritative registry. Read failures must never be treated as absence. */
public interface WorldRepository {
    Optional<WorldSnapshot> load();

    /** Atomically replace a validated snapshot, marking only actual changes dirty. */
    void save(WorldSnapshot snapshot);
}
