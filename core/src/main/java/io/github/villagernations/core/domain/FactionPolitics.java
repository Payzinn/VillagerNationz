package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.SplittableRandom;
import java.util.UUID;

/** Independent streams. Neither eligibility checks nor a second sponsor consume another roll. */
final class FactionPolitics {
    private FactionPolitics() {}

    static long seed(UUID world, PoliticalSide a, PoliticalSide b, long due, int stream) {
        long salt = world.getMostSignificantBits() ^ Long.rotateLeft(world.getLeastSignificantBits(), 7)
            ^ (a.faction() ? 0x7d2ef46dL : 0L) ^ (b.faction() ? 0xcc903ad9L : 0L);
        return Politics.seed(new SettlementId(a.id()), new SettlementId(b.id()), due)
            ^ salt ^ (stream * 0xd1b54a32d192ed03L);
    }

    static boolean roll(UUID world, PoliticalSide a, PoliticalSide b, long due, int stream, int percent) {
        return new SplittableRandom(seed(world, a, b, due, stream)).nextInt(100) < percent;
    }

    static int support(int score, long age, int interval, Personality traits) {
        long mature = Math.min(age, 12L * interval) * 100 / (12L * interval);
        long value = 20 * (score + 100) + 25 * mature + 20 * traits.diplomacy()
            + 15 * (100 - traits.independence());
        return Math.max(1, Math.min(99, (int) (value / 100)));
    }

    static int departure(Personality p) {
        return 5 + (p.independence() + 100 - p.loyalty()) / 8;
    }
}
