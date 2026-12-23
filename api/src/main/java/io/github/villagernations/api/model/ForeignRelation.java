package io.github.villagernations.api.model;

/** Shared political position, separate from the local settlement-to-settlement score. */
public record ForeignRelation(PoliticalSide first, PoliticalSide second,
                              DiplomaticRelationView.Status status, int score) {}
