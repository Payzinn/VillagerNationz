package io.github.villagernations.core;

import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.port.WorldRepository;
import io.github.villagernations.core.validation.RegistryValidation;
import java.util.Optional;

final class InMemoryWorldRepository implements WorldRepository {
    private WorldSnapshot state;
    int writes;

    @Override
    public Optional<WorldSnapshot> load() {
        return Optional.ofNullable(state);
    }

    @Override
    public void save(WorldSnapshot next) {
        RegistryValidation.requireValid(next);
        if (!next.equals(state)) {
            state = next;
            writes++;
        }
    }
}
