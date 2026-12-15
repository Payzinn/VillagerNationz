package io.github.villagernations.core;

import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.port.WorldRepository;
import io.github.villagernations.core.domain.SettlementRegistry;
import java.util.Optional;

final class InMemoryWorldRepository implements WorldRepository {
    private SettlementRegistry state;
    int writes;

    @Override
    public Optional<SettlementRegistry> registry() {
        return Optional.ofNullable(state);
    }

    @Override
    public void markChanged() {
        writes++;
    }

    @Override
    public void save(WorldSnapshot next) {
        if (!next.equals(load().orElse(null))) {
            state = new SettlementRegistry(next);
            writes++;
        }
    }
}
