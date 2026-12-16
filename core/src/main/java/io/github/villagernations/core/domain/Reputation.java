package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;

/** Sparse server ledger. A confirmed event belongs to its original server tick, even on redelivery. */
public final class Reputation {
    public static final long DAY = 24000;
    public enum Cause {
        VILLAGER_HURT(-5), VILLAGER_KILLED(-25), GUARD_HURT(-5), GUARD_KILLED(-20), GOLEM_KILLED(-20),
        TRADE(1), CURE(20), RAID(25), EMERALD(1), EMERALD_BLOCK(5);

        private final int delta;
        Cause(int delta) { this.delta = delta; }
    }

    public record Pair(PlayerId player, SettlementId settlement) {
        public Pair {
            Objects.requireNonNull(player);
            Objects.requireNonNull(settlement);
        }
    }

    public record Action(UUID id, long tick, Pair pair, Cause cause) {
        public Action {
            Objects.requireNonNull(id);
            Objects.requireNonNull(pair);
            Objects.requireNonNull(cause);
            if (tick < 0) throw new IllegalArgumentException("Negative tick");
        }
    }

    /** Typed notification for downstream history consumers. Published only after a committed change. */
    public record Changed(long sequence, Action action, String settlementName, int before, int after) {
        public static final String TYPE = "villagernations:reputation.changed";
    }

    public record Entry(int score, long tick, int trades, int gifts, boolean cured, boolean defended,
                        Set<UUID> events) {
        public Entry {
            events = Set.copyOf(events);
            if (score < -100 || score > 100 || tick < 0 || trades < 0 || trades > 100
                    || gifts < 0 || gifts > 100 || events.isEmpty()) {
                throw new IllegalArgumentException("Invalid reputation entry");
            }
        }
    }

    private final Map<Pair, Entry> entries = new LinkedHashMap<>();
    private long sequence;

    public long sequence() { return sequence; }
    public Map<Pair, Entry> snapshot() { return Map.copyOf(entries); }

    public void restore(long serial, Map<Pair, Entry> saved) {
        if (sequence != 0 || serial < saved.size() || (saved.isEmpty() && serial != 0)) {
            throw new IllegalArgumentException("Invalid reputation sequence");
        }
        entries.putAll(Map.copyOf(saved));
        sequence = serial;
    }

    public Standing view(Pair pair, ReputationRules rules) {
        var entry = entries.get(pair);
        int score = entry == null ? 0 : entry.score();
        return new Standing(new ReputationView(pair.settlement(), pair.player(), java.math.BigDecimal.valueOf(score)), rules.status(score));
    }

    public Optional<Changed> apply(Action action, long now, ReputationRules rules, String settlementName) {
        var key = action.pair();
        var old = entries.get(key);
        if (action.tick() != now || old != null && (old.tick() > now
                || old.tick() == now && old.events().contains(action.id()))) return Optional.empty();
        boolean sameDay = old != null && old.tick() / DAY == now / DAY;
        int trades = sameDay ? old.trades() : 0;
        int gifts = sameDay ? old.gifts() : 0;
        boolean cured = sameDay && old.cured();
        boolean defended = sameDay && old.defended();
        int before = old == null ? 0 : old.score();
        var cause = action.cause();
        int delta = cause.delta;
        switch (cause) {
            case TRADE -> {
                if (!rules.status(before).tradingAllowed() || ++trades > rules.tradesPerDay()) return Optional.empty();
            }
            case EMERALD, EMERALD_BLOCK -> {
                delta = Math.min(delta, rules.giftPointsPerDay() - gifts);
                if (delta <= 0) return Optional.empty();
                gifts += delta;
            }
            case CURE -> {
                if (cured) return Optional.empty();
                cured = true;
            }
            case RAID -> {
                if (defended) return Optional.empty();
                defended = true;
            }
            default -> { /* Penalties are never subject to positive action quotas. */ }
        }
        int after = Math.max(-100, Math.min(100, before + delta));
        if (after == before) return Optional.empty();
        var ids = new HashSet<UUID>();
        if (old != null && old.tick() == now) ids.addAll(old.events());
        ids.add(action.id());
        sequence = Math.incrementExact(sequence);
        entries.put(key, new Entry(after, now, trades, gifts, cured, defended, ids));
        return Optional.of(new Changed(sequence, action, settlementName, before, after));
    }
}
