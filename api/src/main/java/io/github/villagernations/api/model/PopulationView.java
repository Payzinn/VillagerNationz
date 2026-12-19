package io.github.villagernations.api.model;

import java.util.OptionalLong;

/** Unknown and converted members retain their place. Only confirmed deaths reduce the total. */
public record PopulationView(int loaded, int unloaded, int unknown, int converted, OptionalLong emptySince,
                             boolean trackedFromFounding, int guards, int loadedGuards, int golems) {
    public PopulationView(int loaded, int unloaded, int unknown, int converted, OptionalLong emptySince,
                          boolean trackedFromFounding) {
        this(loaded, unloaded, unknown, converted, emptySince, trackedFromFounding, 0, 0, 0);
    }

    /** A snapshot without explicit coverage cannot establish abandonment. */
    public PopulationView(int loaded, int unloaded, int unknown, int converted, OptionalLong emptySince) {
        this(loaded, unloaded, unknown, converted, emptySince, false);
    }

    public PopulationView {
        if (loadedGuards < 0 || loadedGuards > loaded || loadedGuards > guards || golems < 0
                || guards + converted > loaded + unloaded + unknown || loaded < 0 || unloaded < 0 || unknown < 0 || converted < 0 || converted > loaded + unloaded + unknown
                || (emptySince.isPresent() && (emptySince.getAsLong() < 0 || loaded + unloaded + unknown != 0))) {
            throw new IllegalArgumentException("Invalid census");
        }
    }

    public int total() {
        return loaded + unloaded + unknown;
    }

    public enum Status { INCOMPLETE, ACTIVE, ABANDONED, DESTROYED }

    /** Unobserved sites remain reserved until an actual last death and the configured grace period. */
    public Status status(long now, long graceTicks) {
        if (graceTicks < 0 || now < 0) throw new IllegalArgumentException("Invalid clock");
        if (!trackedFromFounding && total() == 0) return Status.INCOMPLETE;
        if (emptySince.isEmpty()) return Status.ACTIVE;
        return now - emptySince.getAsLong() >= graceTicks ? Status.DESTROYED : Status.ABANDONED;
    }
}
