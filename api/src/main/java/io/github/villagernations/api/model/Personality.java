package io.github.villagernations.api.model;

/** Immutable traits derived from the permanent seed of a single settlement. */
public record Personality(int aggression, int diplomacy, int vindictiveness, int openness,
                          int expansionism, int loyalty, int independence, int caution) {
    public Personality {
        for (int trait : new int[]{aggression, diplomacy, vindictiveness, openness, expansionism,
                loyalty, independence, caution}) {
            if (trait < 0 || trait > 100) throw new IllegalArgumentException("Invalid personality trait");
        }
    }
}
