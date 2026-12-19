package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.DiplomaticRelationView.Status;
import java.util.Optional;
import java.util.UUID;

/** Committed political transition for server history. Names are snapshots, never client broadcasts. */
public record DiplomaticEvent(UUID eventId, long sequence, long tick, Kind kind,
                              SettlementId first, String firstName, SettlementId second, String secondName,
                              Status before, Status after, Optional<NpcId> envoy, Optional<SettlementId> initiator) {
    public enum Kind {
        CONTACT("contact"), FORMED("alliance_formed"), REFUSED("alliance_refused"),
        BROKEN("alliance_broken"), STATUS("status_changed");

        private final String typeId;
        Kind(String key) { typeId = "villagernations:diplomacy." + key; }
        public String typeId() { return typeId; }
    }
}
