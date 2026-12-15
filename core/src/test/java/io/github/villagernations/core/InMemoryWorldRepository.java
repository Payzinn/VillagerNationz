package io.github.villagernations.core;

import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.port.WorldRepository;
import io.github.villagernations.core.domain.SettlementRegistry;
import io.github.villagernations.core.domain.Population;
import java.util.Optional;

final class InMemoryWorldRepository implements WorldRepository {
    private SettlementRegistry state;
    private Population residents;

    @Override
    public Population population() {
        if (residents == null) {
            residents = new Population(state.worldId(), id -> state.find(id).isPresent(), this::markChanged);
        }
        return residents;
    }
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
            if (residents != null && !residents.snapshot().isEmpty()) {
                throw new IllegalStateException("Cannot replace a populated registry");
            }
            state = new SettlementRegistry(next);
            residents = null;
            writes++;
        }
    }
}
