package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.Standing.Status;
import java.util.Arrays;
import java.util.List;

/** First inclusive score of each tier following SWORN_ENEMY. One point is the smallest unit. */
public record ReputationRules(List<Integer> thresholds, int tradesPerDay, int giftPointsPerDay) {
    public static final String DEFAULT_TIERS = "-75,-40,-10,11,51,81";
    public static final ReputationRules DEFAULT = parse(DEFAULT_TIERS, 5, 5);

    public ReputationRules {
        thresholds = List.copyOf(thresholds);
        if (thresholds.size() != 6 || tradesPerDay < 1 || tradesPerDay > 100
                || giftPointsPerDay < 1 || giftPointsPerDay > 100) throw new IllegalArgumentException("Invalid limits");
        int previous = -100;
        for (int value : thresholds) {
            if (value <= previous || value > 100) throw new IllegalArgumentException("Invalid thresholds");
            previous = value;
        }
        if (thresholds.get(2) > 0 || thresholds.get(3) <= 0) throw new IllegalArgumentException("Zero must be neutral");
    }

    public static ReputationRules parse(String tiers, int trades, int gifts) {
        return new ReputationRules(Arrays.stream(tiers.split(",", -1)).map(String::trim)
            .map(Integer::valueOf).toList(), trades, gifts);
    }

    public Status status(int score) {
        int i = 0;
        while (i < thresholds.size() && score >= thresholds.get(i)) i++;
        return Status.values()[i];
    }

    public static int pricePercent(Status status) {
        return switch (status) {
            case DISTRUST -> 25;
            case FRIENDLY -> -10;
            case TRUSTED -> -20;
            case RESPECTED -> -30;
            default -> 0;
        };
    }

    /** Round the adjustment toward zero so the configured percentage is never exceeded. */
    public static int price(Status status, int vanilla, int maxStack) {
        if (!status.tradingAllowed() || vanilla < 1 || vanilla > maxStack) {
            throw new IllegalArgumentException("Unavailable trade");
        }
        return (int) Math.max(1, Math.min(maxStack, vanilla + (long) vanilla * ReputationRules.pricePercent(status) / 100));
    }
}
