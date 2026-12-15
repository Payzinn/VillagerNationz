package io.github.villagernations.core.port;

import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.domain.SettlementRegistry;
import io.github.villagernations.core.domain.Population;
import java.util.Optional;

/** One server's authoritative registry. Read failures must never be treated as absence. */
public interface WorldRepository {
    Optional<SettlementRegistry> registry();
    Population population();

    default Optional<WorldSnapshot> load() {
        return registry().map(SettlementRegistry::snapshot);
    }

    /** Called on the server thread after a successful insertion. */
    void markChanged();

    /** Atomically replace a validated snapshot, marking only actual changes dirty. */
    void save(WorldSnapshot snapshot);
}
