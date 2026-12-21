package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.DiplomaticRelationView.Status;
import java.util.SplittableRandom;

/** Pure decisions. A canonical pair and its logical deadline own the random stream. */
public final class Politics {
    private Politics() {}

    static int expansionism(long seed) { return Math.floorMod(seed, 101); }

    public static Personality traits(long seed) {
        var random = new SplittableRandom(seed);
        return new Personality(random.nextInt(101), random.nextInt(101), random.nextInt(101), random.nextInt(101),
            expansionism(seed), random.nextInt(101), random.nextInt(101), random.nextInt(101));
    }

    public enum Result { NONE, REFUSED, FORMED, BROKEN }
    public record Context(Personality first, Personality second, int distance, boolean adjacent,
                          boolean commonEnemy, int score, boolean allied, int refusals, boolean former) {}
    public record Odds(int affinity, int propose, int accept, int leave) {}
    public record Decision(int score, Result result, boolean firstProposes) {}

    static long seed(SettlementId first, SettlementId second, long due) {
        var a = first.value();
        var b = second.value();
        return a.getMostSignificantBits() ^ Long.rotateLeft(a.getLeastSignificantBits(), 13)
            ^ Long.rotateLeft(b.getMostSignificantBits(), 27) ^ Long.rotateLeft(b.getLeastSignificantBits(), 41)
            ^ (due * 0x9e3779b97f4a7c15L);
    }

    public static Status status(int score, boolean allied) {
        if (allied) return Status.ALLIED;
        if (score <= -60) return Status.HOSTILE;
        if (score <= -20) return Status.RIVAL;
        return score >= 25 ? Status.FRIENDLY : Status.NEUTRAL;
    }

    private static int percent(int n) { return Math.max(1, Math.min(99, n)); }

    public static Odds odds(Context c, DiplomacyRules rules, boolean firstProposes) {
        var a = firstProposes ? c.first : c.second;
        var b = firstProposes ? c.second : c.first;
        int diplomacy = (a.diplomacy() + b.diplomacy()) / 2;
        int aggression = (a.aggression() + b.aggression()) / 2;
        int loyalty = (a.loyalty() + b.loyalty()) / 2;
        int interests = (50 - Math.abs(a.openness() - b.openness())) / 4
            + (50 - Math.abs(a.caution() - b.caution())) / 5;
        int border = c.adjacent ? 12 - (a.expansionism() + b.expansionism()) / 7 : 0;
        int history = Math.min(24, c.refusals * 3) + (c.former ? (a.vindictiveness() + b.vindictiveness()) / 12 : 0);
        int enemy = c.commonEnemy ? 18 : 0;
        int affinity = diplomacy - aggression + interests + border + enemy - history
            + (a.openness() + b.openness() - 100) / 5 - Math.min(30, c.distance / 80);
        int propose = rules.proposal() + (a.diplomacy() - a.independence()) / 4 + c.score / 4 + affinity / 5 + enemy;
        int accept = rules.acceptance() + (b.openness() - b.caution() + b.diplomacy() - b.independence()) / 4
            + c.score / 3 + affinity / 4 + enemy;
        int leave = rules.dissolution() + (50 - loyalty) / 4 - c.score / 6 - affinity / 8;
        return new Odds(affinity, percent(propose), percent(accept), percent(leave));
    }

    public static Decision decide(Context context, DiplomacyRules rules, long seed, boolean unlocked, boolean capacity) {
        var random = new SplittableRandom(seed);
        boolean first = random.nextBoolean();
        var odds = odds(context, rules, first);
        int drift = (odds.affinity - context.score) / 6 + random.nextInt(-14, 15);
        int next = Math.max(-100, Math.min(100, context.score + drift));
        Result result = Result.NONE;
        if (unlocked && context.allied && random.nextInt(100) < odds.leave) {
            result = Result.BROKEN;
            next = Math.max(-100, next - 12);
        } else if (unlocked && capacity && !context.allied && next > -20
                && random.nextInt(100) < odds.propose) {
            result = random.nextInt(100) < odds.accept ? Result.FORMED : Result.REFUSED;
            next = Math.max(-100, Math.min(100, next + (result == Result.FORMED ? 10 : -6)));
        }
        return new Decision(next, result, first);
    }
}
