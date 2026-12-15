package io.github.villagernations.core.validation;

import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.domain.DomainError;
import java.util.HashSet;
import java.util.Optional;

public final class RegistryValidation {
    private RegistryValidation() {}

    public static Optional<DomainError> check(WorldSnapshot snapshot) {
        var ids = new HashSet<SettlementId>();
        for (var entry : snapshot.settlements()) {
            if (!ids.add(entry.id())) return Optional.of(DomainError.DUPLICATE_SETTLEMENT_ID);
        }
        return Optional.empty();
    }

    public static void requireValid(WorldSnapshot snapshot) {
        check(snapshot).ifPresent(error -> {
            throw new IllegalArgumentException(error.name());
        });
    }
}
