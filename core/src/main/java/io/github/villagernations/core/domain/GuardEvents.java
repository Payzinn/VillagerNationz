package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.GuardBook.*;
import java.util.*;
import java.util.function.*;

/** Server-thread participation only. No pathing, spawning or ownership transfer. */
public final class GuardEvents implements AutoCloseable {
    public enum Result {
        RESERVED, STARTED, COMPLETED, CANCELLED, EXPIRED, RESTART, STOPPED, DISABLED, DEATH, ABSENT,
        CONFLICT, TARGET_LEFT, WRONG_WORLD, STALE, REPLAY, CHANGED, INVALID_GROUP, INVALID_TIME,
        CAPACITY, UNAVAILABLE, BUSY, NO_ALLIANCE, WRONG_DIMENSION, DESTROYED, PAUSED, WRONG_PHASE;

        boolean transition() {
            return switch (this) {
                case WRONG_WORLD, STALE, REPLAY, CHANGED, INVALID_GROUP, INVALID_TIME,
                     CAPACITY, BUSY, PAUSED, WRONG_PHASE -> false;
                default -> true;
            };
        }
    }

    /** Internal transition stream. The event key identifies the group, the sequence identifies the change. */
    public record Transition(long sequence, Request request, Result reason, long tick) {}
    public record Stats(int reserved, int active, int live, int available, int assigned, int waiting,
                        int conflicts, long expired, long nextDeadline, long maxDelay, long maxReviewDelay, Result lastRefusal) {}

    public interface Witness {
        boolean present(NpcView guard, String dimension);
        boolean online(PlayerId target, String dimension);
    }

    private record Due(long tick, long id) {}
    private record Pause(long until, PlayerId player) {}
    private static final Comparator<Due> ORDER = Comparator.comparingLong(Due::tick).thenComparingLong(Due::id);
    public static final int RECHECK_TICKS = 20;
    private static final int SLICE = 16;

    private GuardBook book;
    private SettlementRegistry registry;
    private Population population;
    private final Map<NpcId, Long> owners = new HashMap<>();
    private final Map<PlayerId, Long> targets = new HashMap<>();
    private final Set<NpcId> confirmed = new HashSet<>();
    private final Set<NpcId> conflicts = new HashSet<>();
    private final NavigableSet<Due> deadlines = new TreeSet<>(ORDER);
    private final NavigableSet<Due> reviews = new TreeSet<>(ORDER);
    private final Map<Long, Due> reviewIndex = new HashMap<>();
    private final NavigableSet<Pause> pauses = new TreeSet<>(Comparator.comparingLong(Pause::until)
        .thenComparing(p -> p.player.value()));
    private final long recoveryFence;
    private Thread owner = Thread.currentThread();
    private Predicate<SettlementId> live;
    private LongSupplier time;
    private BooleanSupplier enabled;
    private IntSupplier cooldown;
    private Runnable dirty;
    private Consumer<Transition> events;
    private Witness witness;
    private int active, available;
    private long maxDelay, maxReviewDelay;
    private long disabledFence;
    private boolean closed;
    private Result refusal;

    public GuardEvents(SettlementRegistry registry, Population population, Predicate<SettlementId> live,
                       LongSupplier time, BooleanSupplier enabled, IntSupplier cooldown, Witness witness,
                       Runnable dirty, Consumer<Transition> events) {
        this.registry = registry;
        book = registry.guardBook();
        this.population = population;
        this.live = live;
        this.time = time;
        this.enabled = enabled;
        this.cooldown = cooldown;
        this.witness = witness;
        this.dirty = dirty;
        this.events = events;
        recoveryFence = book.issued;
        book.pending.values().forEach(this::index);
        book.pauses.forEach((p, until) -> pauses.add(new Pause(until, p)));
        population.onGuardChange(row -> unavailable(row.id(), row.presence() == NpcView.Presence.DECEASED
            ? Result.DEATH : Result.ABSENT));
    }

    private void index(Assignment a) {
        var request = a.request();
        long id = request.key().number();
        deadlines.add(new Due(request.deadline(), id));
        request.target().ifPresent(p -> targets.put(p, id));
        for (var npc : request.guards()) {
            owners.put(npc, id);
            if (confirmed.contains(npc)) available--;
        }
        if (a.active()) active++;
        review(id, a.created());
    }

    private void review(long id, long tick) {
        var due = new Due(tick + RECHECK_TICKS, id);
        reviewIndex.put(id, due);
        reviews.add(due);
    }

    private long now() {
        if (closed || Thread.currentThread() != owner) throw new IllegalStateException("Inactive guard session");
        return Math.max(book.lastTick, time.getAsLong());
    }

    public Key nextKey() {
        now();
        return new Key(registry.worldId(), book.issued + 1);
    }

    public Stats stats() {
        now();
        return new Stats(book.pending.size() - active, active, population.liveGuards(), available, owners.size(),
            population.liveGuards() - confirmed.size(), conflicts.size(), book.expired,
            deadlines.isEmpty() ? Long.MAX_VALUE : deadlines.first().tick, maxDelay, maxReviewDelay, refusal);
    }

    public boolean available(NpcId id) {
        now();
        return confirmed.contains(id) && !owners.containsKey(id);
    }

    /** Only the observing adapter can establish a current-session witness. */
    public void confirm(NpcId id) {
        now();
        var row = population.find(id).orElseThrow();
        var dimension = row.settlement().flatMap(home -> GuardBook.dimension(registry, home));
        if (dimension.isEmpty() || row.form() != NpcView.Form.GUARD || row.presence() != NpcView.Presence.LOADED
                || !live.test(row.settlement().orElseThrow()) || !witness.present(row, dimension.get())) {
            unavailable(id, Result.ABSENT);
            return;
        }
        conflicts.remove(id);
        if (confirmed.add(id) && !owners.containsKey(id)) available++;
    }

    public void conflict(NpcId id) {
        now();
        conflicts.add(id);
        unavailable(id, Result.CONFLICT);
    }

    public void absent(NpcId id) {
        now();
        unavailable(id, Result.ABSENT);
    }

    private void unavailable(NpcId id, Result reason) {
        if (confirmed.remove(id) && !owners.containsKey(id)) available--;
        if (reason == Result.DEATH) conflicts.remove(id);
        var number = owners.get(id);
        if (number != null) end(number, reason, now());
    }

    public void disconnected(PlayerId id) {
        long tick = now();
        var number = targets.get(id);
        if (number != null) end(number, Result.TARGET_LEFT, tick);
    }

    private Result reject(Result reason) {
        refusal = reason;
        return reason;
    }

    /** Admission and reservation are one commit. No key or member is consumed on refusal. */
    public Result reserve(Request r) {
        long tick = now();
        if (!registry.worldId().equals(r.key().world())) return reject(Result.WRONG_WORLD);
        long number = r.key().number();
        var prior = book.pending.get(number);
        if (prior != null) return prior.request().equals(r) ? Result.REPLAY : reject(Result.CHANGED);
        if (number != book.issued + 1 || number > Long.MAX_VALUE / 3) return reject(Result.STALE);
        if (!enabled.getAsBoolean()) return reject(Result.DISABLED);
        if (!r.validGroup()) return reject(Result.INVALID_GROUP);
        if (r.deadline() <= tick || r.deadline() - tick > GuardBook.MAX_TICKS) return reject(Result.INVALID_TIME);
        if (book.pending.size() >= GuardBook.CAPACITY) return reject(Result.CAPACITY);
        if (r.target().isPresent()) {
            var player = r.target().get();
            if (targets.containsKey(player)) return reject(Result.BUSY);
            if (book.pauses.getOrDefault(player, 0L) > tick) return reject(Result.PAUSED);
            if (!book.pauses.containsKey(player) && targets.size() + pauses.size() >= GuardBook.CAPACITY)
                return reject(Result.CAPACITY);
        }
        var error = invalid(r);
        if (error != null) return reject(error);
        r.target().ifPresent(this::clearPause);
        var a = new Assignment(r, tick, false);
        book.issued = number;
        book.pending.put(number, a);
        index(a);
        return publish(r, Result.RESERVED, tick);
    }

    private Result invalid(Request r) {
        var dimension = GuardBook.dimension(registry, r.source());
        if (dimension.isEmpty() || !live.test(r.source())) return Result.DESTROYED;
        if (r.target().isPresent() && !witness.online(r.target().get(), dimension.get())) return Result.TARGET_LEFT;
        for (var id : r.guards()) {
            if (conflicts.contains(id)) return Result.CONFLICT;
            var other = owners.get(id);
            if (other != null && other != r.key().number()) return Result.BUSY;
            var row = population.find(id).orElse(null);
            if (row == null || row.form() != NpcView.Form.GUARD || row.settlement().isEmpty()
                    || row.presence() != NpcView.Presence.LOADED || !confirmed.contains(id)) return Result.UNAVAILABLE;
            var home = row.settlement().get();
            if (!live.test(home)) return Result.DESTROYED;
            if (!dimension.equals(GuardBook.dimension(registry, home))) return Result.WRONG_DIMENSION;
            if (!home.equals(r.source()) && (!r.aid() || !registry.diplomacy().allies(r.source(), live).contains(home)))
                return Result.NO_ALLIANCE;
            if (!witness.present(row, dimension.get())) return Result.ABSENT;
        }
        return null;
    }

    public Result start(Key key) { return transition(key, Result.STARTED); }
    public Result finish(Key key) { return transition(key, Result.COMPLETED); }
    public Result cancel(Key key) { return transition(key, Result.CANCELLED); }

    private Result transition(Key key, Result action) {
        long tick = now();
        if (!key.world().equals(registry.worldId())) return reject(Result.WRONG_WORLD);
        var a = book.pending.get(key.number());
        if (a == null) return reject(Result.STALE);
        var r = a.request();
        var stop = stopReason(r, tick);
        if (stop != null) {
            if (action == Result.STARTED) refusal = stop;
            return end(key.number(), stop, tick);
        }
        if (action == Result.COMPLETED && !a.active()) return reject(Result.WRONG_PHASE);
        if (action != Result.STARTED) return end(key.number(), action, tick);
        if (a.active()) return Result.REPLAY;
        book.pending.put(key.number(), new Assignment(r, a.created(), true));
        active++;
        return publish(r, action, tick);
    }

    private Result stopReason(Request request, long tick) {
        if (request.key().number() <= recoveryFence) return Result.RESTART;
        if (request.key().number() <= disabledFence || !enabled.getAsBoolean()) return Result.DISABLED;
        if (tick >= request.deadline()) return Result.EXPIRED;
        return invalid(request);
    }

    private Result end(long number, Result reason, long tick) {
        var a = book.pending.remove(number);
        if (number <= recoveryFence) reason = Result.RESTART;
        if (a.active()) active--;
        var r = a.request();
        deadlines.remove(new Due(r.deadline(), number));
        reviews.remove(reviewIndex.remove(number));
        if (reason == Result.EXPIRED) book.expired++;
        maxDelay = Math.max(maxDelay, tick - r.deadline());
        for (var id : r.guards()) {
            if (!owners.remove(id, number)) throw new IllegalStateException("Lost guard reservation");
            if (confirmed.contains(id)) {
                var row = population.find(id).orElseThrow();
                var home = row.settlement().orElseThrow();
                if (live.test(home) && witness.present(row, GuardBook.dimension(registry, home).orElseThrow())) available++;
                else confirmed.remove(id);
            }
        }
        r.target().ifPresent(player -> {
            targets.remove(player);
            long until = tick + cooldown.getAsInt();
            book.pauses.put(player, until);
            pauses.add(new Pause(until, player));
        });
        return publish(r, reason, tick);
    }

    private Result publish(Request request, Result reason, long tick) {
        book.lastTick = tick;
        book.last = new Last(request.key(), reason, request.deadline());
        var transition = new Transition(++book.sequence, request, reason, tick);
        dirty.run();
        events.accept(transition);
        return reason;
    }

    private void clearPause(PlayerId player) {
        var until = book.pauses.remove(player);
        if (until != null) pauses.remove(new Pause(until, player));
    }

    /** At most half a politics slice. Expiration and restart precede rolling presence checks. */
    public int tick(BooleanSupplier timeLeft) {
        return tick(timeLeft, false);
    }

    public int tick(BooleanSupplier timeLeft, boolean deferWork) {
        long tick = now();
        if (!book.pending.isEmpty() && !enabled.getAsBoolean()) disabledFence = book.issued;
        // Remember a brief disable even on the slice owed to diplomacy.
        if (deferWork) return 0;
        int work = 0;
        while (work < SLICE && (work == 0 || timeLeft.getAsBoolean())) {
            if (!book.pending.isEmpty() && book.pending.firstKey() <= recoveryFence) {
                end(book.pending.firstKey(), Result.RESTART, tick);
            } else if (!deadlines.isEmpty() && deadlines.first().tick <= tick) {
                end(deadlines.first().id, Result.EXPIRED, tick);
            } else if (!book.pending.isEmpty() && book.pending.firstKey() <= disabledFence) {
                end(book.pending.firstKey(), Result.DISABLED, tick);
            } else if (!pauses.isEmpty() && pauses.first().until <= tick) {
                clearPause(pauses.first().player);
                dirty.run();
            } else if (!reviews.isEmpty() && reviews.first().tick <= tick) {
                var due = reviews.pollFirst();
                maxReviewDelay = Math.max(maxReviewDelay, tick - due.tick);
                long id = due.id;
                var reason = invalid(book.pending.get(id).request());
                if (reason != null) end(id, reason, tick);
                else review(id, tick);
            } else break;
            work++;
        }
        return work;
    }

    /** Called before the last world save, outside the running tick scheduler. */
    public void stopping() {
        long tick = now();
        while (!book.pending.isEmpty()) end(book.pending.firstKey(), Result.STOPPED, tick);
    }

    @Override public void close() {
        population.onGuardChange(ignored -> {});
        closed = true;
        owner = null;
        population = null;
        registry = null;
        book = null;
        witness = null;
        live = null;
        time = null;
        enabled = null;
        cooldown = null;
        events = null;
        dirty = null;
        owners.clear();
        confirmed.clear();
        conflicts.clear();
        targets.clear();
        deadlines.clear();
        reviews.clear();
        reviewIndex.clear();
        pauses.clear();
    }
}
