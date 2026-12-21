package io.github.villagernations.core.domain;

/** Server policy. All probabilities use integer percentages, times are game ticks. */
public record DiplomacyRules(int radius, int interval, int share, int proposal, int acceptance,
                             int dissolution, int mission, int refusalCycles, int treatyCycles, int allyLimit) {
    public DiplomacyRules(int radius, int interval, int share, int proposal, int acceptance,
                          int dissolution, int mission, int refusalCycles, int treatyCycles) {
        this(radius, interval, share, proposal, acceptance, dissolution, mission, refusalCycles,
            treatyCycles, Diplomacy.ALLY_LIMIT);
    }

    public static final DiplomacyRules DEFAULT = new DiplomacyRules(1024, 48000, 50, 25, 45, 6, 30, 2, 4);
    public static final int MAX_RADIUS = 2048;

    /** A future common-state rate replaces, never adds to, the direct alliance rate. */
    public int transferPercent(java.util.OptionalInt commonStateRate) {
        int rate = commonStateRate.orElse(share);
        if (rate < 0 || rate > 100) throw new IllegalArgumentException("Invalid sharing rate");
        return rate;
    }

    public DiplomacyRules {
        if (allyLimit < 1 || allyLimit > Diplomacy.STORED_ALLY_LIMIT
                || radius < 1 || radius > MAX_RADIUS || interval < 200 || interval > 2400000
                || share < 0 || share > 100 || refusalCycles < 1 || refusalCycles > 100
                || treatyCycles < 1 || treatyCycles > 100) throw new IllegalArgumentException("Invalid diplomacy policy");
        for (int chance : new int[]{proposal, acceptance, dissolution, mission}) {
            if (chance < 1 || chance > 99) throw new IllegalArgumentException("Invalid probability");
        }
    }
}
