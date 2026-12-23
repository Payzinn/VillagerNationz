package io.github.villagernations.api.model;

/** Active faction. Aggregates reflect the census and territorial registry at query time. */
public record FactionSnapshot(FactionView membership, String name, int rgb, long foundedAtTick,
                              long population, long chunks) {}
