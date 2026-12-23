package io.github.villagernations.api;

import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.api.model.NpcId;
import io.github.villagernations.api.model.NpcView;
import io.github.villagernations.api.model.PopulationView;
import io.github.villagernations.api.model.PlayerId;
import io.github.villagernations.api.model.Standing;
import io.github.villagernations.api.model.TerritoryView;
import io.github.villagernations.api.model.DiplomaticRelationView;
import io.github.villagernations.api.model.Personality;
import io.github.villagernations.api.model.FactionId;
import io.github.villagernations.api.model.FactionSnapshot;
import io.github.villagernations.api.model.ForeignRelation;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Experimental read-only API for trusted server code. Call on the owning server thread
 * while the server is running. Never forward the registry to untrusted clients.
 * Arguments and results are non-null. Snapshots can be retained after shutdown.
 */
public interface VillagerNationsApi {
    /** Active state by persistent ID. Absent for dissolved states. */
    default Optional<FactionSnapshot> faction(FactionId id) { return Optional.empty(); }

    /** Active membership of a registered settlement. */
    default Optional<FactionSnapshot> factionOf(SettlementId id) { return Optional.empty(); }

    /** Political representatives of two settlements. Empty for one side or an absent center. */
    default Optional<ForeignRelation> foreignRelation(SettlementId a, SettlementId b) { return Optional.empty(); }

    /** Returns the supported API version. */
    default ApiVersion version() {
        return ApiVersion.CURRENT;
    }

    /** Returns an immutable snapshot or throws IllegalStateException outside the session. */
    WorldSnapshot snapshot();

    /** Empty for an unknown settlement. An unseen player has zero points. */
    Optional<Standing> reputation(PlayerId player, SettlementId settlement);

    /** Empty for missing centers. Registered strangers have status UNKNOWN. */
    Optional<DiplomaticRelationView> relation(SettlementId first, SettlementId second);

    /** Direct active allies in stable UUID order. */
    List<SettlementId> allies(SettlementId id);

    Optional<Personality> personality(SettlementId id);

    /** Logical identity, including confirmed deaths. */
    Optional<NpcView> npc(NpcId id);

    /** Current physical identity lookup. */
    Optional<NpcView> representation(java.util.UUID entityId);

    /** Live and unresolved member IDs, detached from server indexes. */
    List<NpcId> members(SettlementId id);

    /** Indexed ownership across dimensions. No terrain access. */
    Optional<TerritoryView> owner(ChunkKey chunk);

    /** Detached chunks in acquisition order, empty if unknown or unclaimed. */
    List<ChunkKey> territory(SettlementId id);

    /** Indexed census. Empty for unknown settlements. */
    Optional<PopulationView> population(SettlementId id);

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
