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
                        Set<UUID> events, int remainder) {
        public Entry(int score, long tick, int trades, int gifts, boolean cured, boolean defended, Set<UUID> events) {
            this(score, tick, trades, gifts, cured, defended, events, 0);
        }

        public Entry {
            events = Set.copyOf(events);
            if (score < -100 || score > 100 || tick < 0 || trades < 0 || trades > 100
                    || gifts < 0 || gifts > 100 || events.isEmpty() || remainder < -99 || remainder > 99
                    || score == 100 && remainder > 0 || score == -100 && remainder < 0) {
                throw new IllegalArgumentException("Invalid reputation entry");
            }
        }
    }

    // The insertion offset is stable for the lifetime of a pair. Keep it with the
    // value instead of maintaining a second map and a boxed offset per player.
    private record Row(int offset, Entry value) {}
    private final Map<Pair, Row> entries = new LinkedHashMap<>();
    private final Map<SettlementId, List<PlayerId>> players = new HashMap<>();
    private long sequence;

    private Entry entry(Pair pair) {
        var row = entries.get(pair);
        return row == null ? null : row.value();
    }

    private void put(Pair pair, Entry value) {
        var old = entries.get(pair);
        if (old == null) {
            var list = players.computeIfAbsent(pair.settlement(), id -> new ArrayList<>());
            entries.put(pair, new Row(list.size(), value));
            list.add(pair.player());
        } else {
            entries.put(pair, new Row(old.offset(), value));
        }
    }

    int count(SettlementId id) { return players.getOrDefault(id, List.of()).size(); }
    int offset(Pair pair) {
        var row = entries.get(pair);
        return row == null ? Integer.MAX_VALUE : row.offset();
    }
    PlayerId player(SettlementId id, int index) { return players.get(id).get(index); }

    long lastTick(Pair pair) {
        var row = entry(pair);
        return row == null ? 0 : row.tick();
    }

    int score(Pair pair) {
        var row = entry(pair);
        return row == null ? 0 : row.score();
    }

    /** Apply signed hundredths once. No direct action, quota consumption or further distribution. */
    void receive(Pair pair, int hundredths, long now, UUID token) {
        if (hundredths == 0) return;
        var old = entry(pair);
        if (old != null && (old.tick() > now || old.tick() == now && old.events().contains(token))) return;
        int before = score(pair);
        // A capped whole score can still have an inward fraction. Cancel it before clipping.
        int residual = old == null ? 0 : old.remainder();
        if (residual == 0 && (before == 100 && hundredths > 0 || before == -100 && hundredths < 0)) return;
        int sum = hundredths + residual;
        int points = Math.max(-100, Math.min(100, before + sum / 100));
        boolean sameDay = old != null && now / DAY == old.tick() / DAY;
        var ids = new HashSet<UUID>();
        if (old != null && old.tick() == now) ids.addAll(old.events());
        ids.add(token);
        var next = new Entry(points, now, sameDay ? old.trades() : 0, sameDay ? old.gifts() : 0,
            sameDay && old.cured(), sameDay && old.defended(), ids, carry(points, sum % 100));
        sequence = Math.incrementExact(sequence);
        put(pair, next);
    }

    private static int carry(int score, int remainder) {
        if (score == 100 && remainder > 0 || score == -100 && remainder < 0) return 0;
        return remainder;
    }

    public long sequence() { return sequence; }
    public int size() { return entries.size(); }

    /** Synchronous ordered traversal of immutable pairs and values. */
    public void visit(java.util.function.BiConsumer<Pair, Entry> visitor) {
        entries.forEach((key, row) -> visitor.accept(key, row.value()));
    }

    public Map<Pair, Entry> snapshot() {
        var copy = new LinkedHashMap<Pair, Entry>();
        visit(copy::put);
        return Collections.unmodifiableMap(copy);
    }

    public void restore(long serial, Map<Pair, Entry> saved) {
        if (sequence != 0 || serial < saved.size() || (saved.isEmpty() && serial != 0)) {
            throw new IllegalArgumentException("Invalid reputation sequence");
        }
        // Row order is part of the persisted cursor of an in-progress treaty.
        saved.forEach(this::put);
        sequence = serial;
    }

    public Standing view(Pair pair, ReputationRules rules) {
        var entry = entry(pair);
        int score = entry == null ? 0 : entry.score();
        return new Standing(new ReputationView(pair.settlement(), pair.player(), java.math.BigDecimal.valueOf(score)), rules.status(score));
    }

    public Optional<Changed> apply(Action action, long now, ReputationRules rules, String settlementName) {
        var key = action.pair();
        var old = entry(key);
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
                if (gifts + delta > rules.giftPointsPerDay() || before + delta > 100) return Optional.empty();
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
        put(key, new Entry(after, now, trades, gifts, cured, defended, ids,
            carry(after, old == null ? 0 : old.remainder())));
        return Optional.of(new Changed(sequence, action, settlementName, before, after));
    }
}
