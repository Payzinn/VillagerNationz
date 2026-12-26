package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;

/** One world's durable assignments. Event keys are world-scoped, strictly increasing and never recycled. */
public final class GuardBook {
    public static final int CAPACITY = 1024;
    public static final int MAX_TICKS = 2_400_000;
    public record Key(UUID world, long number) {
        public Key {
            Objects.requireNonNull(world);
            if (number <= 0) throw new IllegalArgumentException("Invalid event number");
        }
    }

    /** The requested membership is fixed, even before activation. */
    public record Request(Key key, SettlementId source, List<NpcId> guards, boolean aid,
                          Optional<PlayerId> target, long deadline) {
        public Request {
            Objects.requireNonNull(key);
            Objects.requireNonNull(source);
            Objects.requireNonNull(target);
            guards = guards.stream().sorted(Comparator.comparing(NpcId::value)).toList();
        }

        boolean validGroup() {
            return guards.size() >= 2 && guards.size() <= 5 && new HashSet<>(guards).size() == guards.size();
        }
    }

    public record Assignment(Request request, long created, boolean active) {}
    /** Latest committed transition only. The serial watermark deduplicates all earlier keys. */
    public record Last(Key key, GuardEvents.Result reason, long deadline) {}

    public record Snapshot(long issued, long sequence, long lastTick, long expired, Optional<Last> last,
                           List<Assignment> pending, Map<PlayerId, Long> pauses) {
        public Snapshot {
            pending = List.copyOf(pending);
            pauses = Map.copyOf(pauses);
        }
    }

    final NavigableMap<Long, Assignment> pending = new TreeMap<>();
    final Map<PlayerId, Long> pauses = new HashMap<>();
    long issued, sequence, lastTick, expired;
    Last last;

    public Snapshot snapshot() {
        return new Snapshot(issued, sequence, lastTick, expired, Optional.ofNullable(last), List.copyOf(pending.values()), pauses);
    }

    /** Validate the entire detached section before publishing it. Physical absence is normal here. */
    public void restore(Snapshot state, SettlementRegistry registry, Population population) {
        if (issued != 0 || state.issued < 0 || state.issued > Long.MAX_VALUE / 3 || state.lastTick < 0
                || state.pending.size() > CAPACITY || state.pauses.size() > CAPACITY
                || state.expired < 0 || state.expired > state.issued - state.pending.size()) {
            throw new IllegalArgumentException("Invalid event header");
        }
        var players = new HashSet<PlayerId>();
        for (var entry : state.pauses.entrySet()) {
            if (entry.getValue() <= 0 || entry.getValue() - state.lastTick > MAX_TICKS)
                throw new IllegalArgumentException("Invalid event pause");
            players.add(entry.getKey());
        }
        var participants = new HashSet<NpcId>();
        long previous = 0;
        long minimum = 2 * state.issued - state.pending.size();
        for (var row : state.pending) {
            var r = row.request;
            var dimension = dimension(registry, r.source).orElseThrow(() -> new IllegalArgumentException("Unknown source"));
            if (!registry.worldId().equals(r.key.world) || r.key.number <= previous || r.key.number > state.issued
                    || !r.validGroup() || row.created < 0 || row.created > state.lastTick || r.deadline <= row.created
                    || r.deadline - row.created > MAX_TICKS || r.target.filter(p -> !players.add(p)).isPresent()) {
                throw new IllegalArgumentException("Invalid group event");
            }
            previous = r.key.number;
            if (row.active) minimum++;
            for (var id : r.guards) {
                var npc = population.find(id).orElseThrow(() -> new IllegalArgumentException("Unknown guard"));
                var home = npc.settlement().orElseThrow(() -> new IllegalArgumentException("Unassigned guard"));
                if (npc.form() != NpcView.Form.GUARD || npc.presence() == NpcView.Presence.DECEASED
                        || !participants.add(id) || !r.aid && !home.equals(r.source)
                        || !dimension(registry, home).filter(dimension::equals).isPresent()) {
                    throw new IllegalArgumentException("Invalid event participant");
                }
            }
        }
        if (players.size() > CAPACITY || state.pauses.size() > state.issued - state.pending.size()
                || state.sequence < minimum || state.sequence > minimum + state.issued - state.pending.size()) {
            throw new IllegalArgumentException("Invalid event sequence");
        }
        if (state.last.isPresent() != (state.issued != 0)) throw new IllegalArgumentException("Missing transition");
        state.last.ifPresent(change -> {
            boolean open = change.reason == GuardEvents.Result.RESERVED || change.reason == GuardEvents.Result.STARTED;
            var assignment = state.pending.stream().filter(a -> a.request.key.equals(change.key)).findFirst();
            if (change.key.number > state.issued || !change.key.world.equals(registry.worldId())
                    || change.deadline <= 0 || open != assignment.isPresent()
                    || open && (assignment.get().request.deadline != change.deadline
                        || assignment.get().active != (change.reason == GuardEvents.Result.STARTED))
                    || change.reason == GuardEvents.Result.EXPIRED && change.deadline > state.lastTick
                    || !change.reason.transition()) throw new IllegalArgumentException("Invalid last event");
        });
        last = state.last.orElse(null);
        issued = state.issued;
        sequence = state.sequence;
        lastTick = state.lastTick;
        expired = state.expired;
        for (var row : state.pending) pending.put(row.request.key.number, row);
        pauses.putAll(state.pauses);
    }

    static Optional<String> dimension(SettlementRegistry registry, SettlementId home) {
        return registry.find(home).flatMap(SettlementView::details).map(d -> d.start().dimensionId());
    }
}
