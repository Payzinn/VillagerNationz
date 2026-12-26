package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.NpcView.Form;
import io.github.villagernations.api.model.NpcView.Presence;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;

/** Server-owned census. Entity UUIDs locate current representations, never determine membership. */
public final class Population {
    private static final class Census {
        final Set<NpcId> members = new LinkedHashSet<>();
        final NavigableSet<NpcId> envoys = new TreeSet<>(Comparator.comparing(NpcId::value));
        boolean trackedFromFounding;
        int recorded;
        int loaded;
        int unknown;
        int converted;
        int guards;
        int loadedGuards;
        int golems;
        OptionalLong emptySince = OptionalLong.empty();

        void update(NpcView row, int delta) {
            if (row.presence() == Presence.DECEASED) return;
            if (row.form() == Form.IRON_GOLEM) {
                golems += delta;
                return;
            }
            if (row.form() == Form.VILLAGER && row.presence() != Presence.UNKNOWN) {
                if (delta > 0) envoys.add(row.id());
                else envoys.remove(row.id());
            }
            if (row.form() == Form.GUARD) {
                guards += delta;
                if (row.presence() == Presence.LOADED) loadedGuards += delta;
            }
            if (delta > 0) members.add(row.id());
            else members.remove(row.id());
            if (row.presence() == Presence.LOADED) loaded += delta;
            if (row.presence() == Presence.UNKNOWN) unknown += delta;
            if (row.form() == Form.ZOMBIE_VILLAGER) converted += delta;
        }

        PopulationView view() {
            return new PopulationView(loaded, members.size() - loaded - unknown, unknown, converted, emptySince,
                trackedFromFounding, guards, loadedGuards, golems);
        }
    }

    private int liveGuards;
    private java.util.function.Consumer<NpcView> guardChange = ignored -> {};

    public int liveGuards() { return liveGuards; }

    void onGuardChange(java.util.function.Consumer<NpcView> listener) {
        guardChange = listener;
    }

    private static boolean livingGuard(NpcView row) {
        return row != null && row.form() == Form.GUARD && row.settlement().isPresent()
            && row.presence() != Presence.DECEASED;
    }

    private final SimulationScheduler abandoned = new SimulationScheduler();
    private final UUID world;
    private final Predicate<SettlementId> known;
    private final Runnable dirty;
    private final Map<NpcId, NpcView> rows = new LinkedHashMap<>();
    private final Map<UUID, NpcId> physical = new HashMap<>();
    private final Map<SettlementId, Census> groups = new HashMap<>();

    public Population(UUID world, Predicate<SettlementId> known, Runnable dirty) {
        this.world = Objects.requireNonNull(world);
        this.known = Objects.requireNonNull(known);
        this.dirty = Objects.requireNonNull(dirty);
    }

    public Optional<NpcView> find(NpcId id) {
        return Optional.ofNullable(rows.get(Objects.requireNonNull(id)));
    }

    public Optional<NpcView> entity(UUID uuid) {
        return Optional.ofNullable(rows.get(physical.get(Objects.requireNonNull(uuid))));
    }

    public PopulationView census(SettlementId id) {
        var group = groups.get(Objects.requireNonNull(id));
        return group == null ? new PopulationView(0, 0, 0, 0, OptionalLong.empty()) : group.view();
    }

    /** One existing villager can represent its settlement in an abstract mission. */
    public Optional<NpcId> envoy(SettlementId id) {
        var group = groups.get(id);
        return group == null || group.envoys.isEmpty() ? Optional.empty() : Optional.of(group.envoys.first());
    }

    public List<NpcId> members(SettlementId id) {
        var group = groups.get(Objects.requireNonNull(id));
        return group == null ? List.of() : List.copyOf(group.members);
    }

    public List<NpcView> snapshot() {
        return List.copyOf(rows.values());
    }

    private Census group(SettlementId id) {
        return groups.computeIfAbsent(id, key -> new Census());
    }

    /** Restore before attaching entities. Never trust a previous process's loaded flag. */
    public void restore(NpcView row) {
        if (rows.containsKey(row.id()) || physical.containsKey(row.entityId()) || row.presence() == Presence.LOADED
                || row.settlement().filter(known.negate()).isPresent()) {
            throw new IllegalArgumentException("Invalid population record");
        }
        put(row);
    }

    /** Only for an atomic founding roster or its validated save, never inferred from loaded chunks. */
    public void trackFromFounding(SettlementId id) {
        var census = groups.get(id);
        if (census == null || census.recorded < 3) throw new IllegalArgumentException("Missing founding roster");
        if (!census.trackedFromFounding) {
            census.trackedFromFounding = true;
            dirty.run();
        }
    }

    public void restoreEmpty(SettlementId id, long tick) {
        if (!known.test(id) || tick < 0 || census(id).total() != 0 || census(id).emptySince().isPresent()) {
            throw new IllegalArgumentException("Invalid abandonment");
        }
        if (census(id).trackedFromFounding()) abandon(id, tick);
    }

    private void abandon(SettlementId id, long tick) {
        group(id).emptySince = OptionalLong.of(tick);
        abandoned.schedule(new SimulationScheduler.Task(tick, id));
    }

    /** Only confirmed last deaths enter this derived index. The grace period can change. */
    public boolean destructionDue(long now, long grace) {
        return abandoned.next() <= now - grace;
    }

    /** A retired node remains part of the census, but has no second expiry. */
    public void forgetExpiry(SettlementId id) {
        census(id).emptySince().ifPresent(since -> {
            var task = new SimulationScheduler.Task(since, id);
            if (abandoned.contains(task)) abandoned.cancel(task);
        });
    }

    SettlementId pollDestroyed(long now, long grace) {
        var task = abandoned.poll(now - grace);
        return task == null ? null : task.id();
    }

    private void put(NpcView row) {
        var previous = rows.put(row.id(), row);
        if (livingGuard(previous)) liveGuards--;
        if (livingGuard(row)) liveGuards++;
        if (previous != null) {
            physical.remove(previous.entityId());
            previous.settlement().ifPresent(id -> group(id).update(previous, -1));
        }
        physical.put(row.entityId(), row.id());
        row.settlement().ifPresent(id -> {
            var group = group(id);
            if (row.form() != Form.IRON_GOLEM && (previous == null || previous.settlement().isEmpty())) group.recorded++;
            group.update(row, 1);
            if (row.form() != Form.IRON_GOLEM && row.presence() != Presence.DECEASED && group.emptySince.isPresent()) {
                forgetExpiry(id);
                group.emptySince = OptionalLong.empty();
            }
        });
    }

    private NpcView change(NpcView next) {
        var old = rows.get(next.id());
        if (next.equals(old)) return old;
        put(next);
        if (old == null || !old.entityId().equals(next.entityId()) || !old.settlement().equals(next.settlement())
                || old.form() != next.form() || persistent(old.presence()) != persistent(next.presence())) dirty.run();
        if (livingGuard(old) && next.presence() == Presence.LOADED && (next.form() != Form.GUARD
                || !old.entityId().equals(next.entityId()))) guardChange.accept(next);
        return next;
    }

    public static Presence persistent(Presence state) {
        return state == Presence.LOADED ? Presence.UNLOADED : state;
    }

    /** Same-world tags pointing at a different representation are quarantined by the caller. */
    public Optional<NpcView> join(UUID entity, Optional<NpcId> tag, Optional<SettlementId> candidate) {
        return join(entity, tag, candidate, Form.VILLAGER);
    }

    public Optional<NpcView> join(UUID entity, Optional<NpcId> tag, Optional<SettlementId> candidate, Form initial) {
        var current = entity(entity);
        if (current.isPresent()) {
            var row = current.get();
            if (row.presence() == Presence.DECEASED) return Optional.empty();
            return Optional.of(change(new NpcView(row.id(), entity, row.settlement().or(() -> candidate.filter(known)),
                row.form(), Presence.LOADED)));
        }
        var id = new NpcId(UUID.nameUUIDFromBytes((world + "/" + entity).getBytes(StandardCharsets.UTF_8)));
        if (rows.containsKey(id) || tag.isPresent()) return Optional.empty();
        return Optional.of(change(new NpcView(id, entity, candidate.filter(known), initial, Presence.LOADED)));
    }

    /** Only an observed conversion can replace a physical UUID. */
    public Optional<NpcView> convert(UUID source, UUID target, Form form) {
        var old = entity(source).orElse(null);
        if (old == null || old.presence() == Presence.DECEASED || old.form() == form
                || old.form() == Form.IRON_GOLEM || form == Form.IRON_GOLEM || physical.containsKey(target)) return Optional.empty();
        return Optional.of(change(new NpcView(old.id(), target, old.settlement(), form, Presence.LOADED)));
    }

    public void leave(UUID entity, Presence reason, long tick) {
        if (tick < 0 || reason == Presence.LOADED) throw new IllegalArgumentException("Invalid departure");
        var old = entity(entity).orElse(null);
        if (old == null || old.presence() == Presence.DECEASED || old.presence() == reason) return;
        var departed = change(new NpcView(old.id(), entity, old.settlement(), old.form(), reason));
        if (reason == Presence.DECEASED && old.form() != Form.IRON_GOLEM) old.settlement().ifPresent(id -> {
            var group = group(id);
            if (group.trackedFromFounding && group.members.isEmpty()) abandon(id, tick);
        });
        if (livingGuard(old)) guardChange.accept(departed);
    }

    /** Prefer a parent's settlement at birth. Otherwise use a reproducible coin flip over sorted IDs. */
    public static Optional<SettlementId> inherit(UUID child, Optional<SettlementId> a, Optional<SettlementId> b,
                                                  Optional<SettlementId> local) {
        if (a.isEmpty()) return b.or(() -> local);
        if (b.isEmpty() || a.equals(b)) return a;
        if (local.equals(a) || local.equals(b)) return local;
        boolean first = a.get().value().compareTo(b.get().value()) < 0;
        return first == ((child.hashCode() & 1) == 0) ? a : b;
    }
}
