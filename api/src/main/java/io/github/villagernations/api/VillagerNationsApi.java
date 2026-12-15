package io.github.villagernations.api;

import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.api.model.ChunkKey;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Experimental read-only API for trusted server code. Call on the owning server thread
 * while the server is running. Never forward the registry to untrusted clients.
 * Arguments and results are non-null. Snapshots can be retained after shutdown.
 */
public interface VillagerNationsApi {
    /** Returns the supported API version. */
    default ApiVersion version() {
        return ApiVersion.CURRENT;
    }

    /** Returns an immutable snapshot or throws IllegalStateException outside the session. */
    WorldSnapshot snapshot();

    /** Returns empty for an unknown settlement. */
    default Optional<SettlementView> settlement(SettlementId id) {
        Objects.requireNonNull(id, "id");
        return snapshot().settlements().stream().filter(view -> view.id().equals(id)).findFirst();
    }

    /** Centers in this chunk, independent of territory or chunk residency. */
    default List<SettlementView> centeredIn(ChunkKey chunk) {
        Objects.requireNonNull(chunk);
        return snapshot().settlements().stream()
            .filter(view -> view.details().map(d -> d.centerChunk().equals(chunk)).orElse(false)).toList();
    }
}
