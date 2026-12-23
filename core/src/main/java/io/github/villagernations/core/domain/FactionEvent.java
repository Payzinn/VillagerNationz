package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;

/** One committed change. A foreign treaty is never re-emitted for its individual members. */
public record FactionEvent(UUID eventId, UUID worldId, long sequence, long due, long tick, Kind kind,
                           List<Participant> participants, Reason reason,
                           DiplomaticRelationView.Status before, DiplomaticRelationView.Status after) {
    public record Participant(PoliticalSide side, String name) {}
    public enum Reason { DECISION, DESTROYED, VOLUNTARY, TOO_FEW, REPRESENTATION }
    public enum Kind {
        CREATED, MEMBER_JOINED, MEMBER_LEFT, CAPITAL_CHANGED, DISSOLVED,
        ALLIANCE_FORMED, ALLIANCE_REFUSED, ALLIANCE_BROKEN, STATUS_CHANGED;

        public String typeId() {
            return "villagernations:faction." + name().toLowerCase(Locale.ROOT);
        }
    }

    public FactionEvent { participants = List.copyOf(participants); }
}
