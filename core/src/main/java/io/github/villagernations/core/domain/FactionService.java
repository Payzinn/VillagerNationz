package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.DiplomaticRelationView.Status;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import static io.github.villagernations.core.domain.ContactIndex.ORDER;
import static io.github.villagernations.core.domain.FactionEvent.*;

/** Per-world political state. A due election is a barrier in the direct diplomacy queue. */
public final class FactionService {
    enum Phase { IDLE, OPINIONS, LEAVE, NOMINATE, VOTE, ADMIT, CONTACTS, FOREIGN }
    static final int PAGE = 16;

    public record Stats(int states, int members, int relations, long due, long overdue, long skipped,
                        String phase, int pending, long refusals, long sequence) {}

    record Pair(PoliticalSide a, PoliticalSide b) implements Comparable<Pair> {
        Pair {
            if (a.equals(b)) throw new IllegalArgumentException("Self political relation");
            if (a.compareTo(b) > 0) { var swap = a; a = b; b = swap; }
        }
        Pair(SettlementId a, SettlementId b) { this(PoliticalSide.of(a), PoliticalSide.of(b)); }
        public int compareTo(Pair other) {
            int order = a.compareTo(other.a);
            return order == 0 ? b.compareTo(other.b) : order;
        }
    }

    record Bid(Pair pair, SettlementId sponsor, long age, int support) implements Comparable<Bid> {
        public int compareTo(Bid other) {
            int rank = Integer.compare(other.support, support);
            if (rank == 0) rank = Long.compare(other.age, age);
            return rank == 0 ? pair.compareTo(other.pair) : rank;
        }
    }

    static final class State {
        final PoliticalSide side;
        final String name;
        final int color;
        final long founded;
        SettlementId capital;
        final NavigableSet<SettlementId> members = new TreeSet<>(ORDER);
        final long[] totals = new long[8];

        State(PoliticalSide side, String name, int color, long founded, SettlementId capital) {
            this.side = side;
            this.name = name;
            this.color = color;
            this.founded = founded;
            this.capital = capital;
        }

        void adjust(Personality p, int sign) {
            int i = 0;
            for (int value : new int[]{p.aggression(), p.diplomacy(), p.vindictiveness(), p.openness(),
                    p.expansionism(), p.loyalty(), p.independence(), p.caution()}) totals[i++] += sign * value;
        }

        private int mean(int i) { return (int) (totals[i] / members.size()); }
        Personality personality() {
            return new Personality(mean(0), mean(1), mean(2), mean(3), mean(4), mean(5), mean(6), mean(7));
        }
    }

    // Only the current transaction needs these cursors. No game objects or iterators survive a tick.
    static final class Round {
        Phase phase = Phase.IDLE;
        SettlementId member, contact;
        Pair cursor;
        Bid voting;
        long sum;
        int count;
        final NavigableMap<PoliticalSide, Set<SettlementId>> leaving = new TreeMap<>();
        final NavigableSet<Bid> approved = new TreeSet<>();
        final Set<PoliticalSide> changed = new TreeSet<>();
        final NavigableMap<Pair, ForeignOffice.Evidence> evidence = new TreeMap<>();
        PoliticalSide enemy;
    }

    final SettlementRegistry registry;
    final Diplomacy graph;
    final NavigableMap<PoliticalSide, State> states = new TreeMap<>();
    final NavigableMap<SettlementId, State> owners = new TreeMap<>(ORDER);
    final NavigableMap<Pair, Long> starts = new TreeMap<>();
    final NavigableMap<Pair, Long> cooldown = new TreeMap<>();
    private final NavigableMap<Long, Set<Pair>> expires = new TreeMap<>();
    final Map<SettlementId, Long> pause = new TreeMap<>(ORDER);
    final Map<SettlementId, Integer> discontent = new TreeMap<>(ORDER);
    final Set<String> names = new HashSet<>();
    final Set<Integer> colors = new HashSet<>();
    final ForeignOffice office = new ForeignOffice(this);
    final List<FactionEvent> events = new ArrayList<>();
    Round round = new Round();
    long epoch = -1, due = Long.MAX_VALUE, sequence, refusals, skipped;
    boolean enabled;
    private int share = 75;

    FactionService(SettlementRegistry registry, Diplomacy graph) {
        this.registry = registry;
        this.graph = graph;
    }

    /** The adapter supplies the first trustworthy server tick for legacy treaties. */
    public boolean configure(boolean on, int percent, long now, int interval) {
        if (percent < 0 || percent > 100) throw new IllegalArgumentException("Invalid faction rate");
        share = percent;
        if (epoch >= 0 && enabled == on) return false;
        if (epoch < 0) epoch = now;
        enabled = on;
        round = new Round();
        due = on ? Math.addExact(now, interval) : Long.MAX_VALUE;
        return true;
    }

    void treaty(SettlementId a, SettlementId b, long start) { starts.put(new Pair(a, b), start); }
    void endTreaty(SettlementId a, SettlementId b) { starts.remove(new Pair(a, b)); }
    int share() { return share; }
    Set<SettlementId> sharingGroup(SettlementId id) {
        var state = enabled ? owners.get(id) : null;
        return state == null ? Set.of() : state.members;
    }

    PoliticalSide side(SettlementId id) {
        var owner = owners.get(id);
        return owner == null ? PoliticalSide.of(id) : owner.side;
    }

    boolean permits(SettlementId a, SettlementId b, int limit) {
        if (graph.treaties(a) >= limit || graph.treaties(b) >= limit) return false;
        // Suspended external treaties still reserve their independent endpoint's slots.
        if (!enabled) return office.capacity(PoliticalSide.of(a)) && office.capacity(PoliticalSide.of(b));
        var left = owners.get(a);
        if (left != owners.get(b)) return false;
        return left != null || office.capacity(PoliticalSide.of(a)) && office.capacity(PoliticalSide.of(b));
    }

    public Optional<ForeignRelation> position(SettlementId a, SettlementId b, Predicate<SettlementId> active) {
        if (!active.test(a) || !active.test(b) || graph.personality(a).isEmpty()
                || graph.personality(b).isEmpty() || side(a).equals(side(b))) return Optional.empty();
        var pair = new Pair(side(a), side(b));
        var link = pair.b.faction() ? office.links.get(pair) : graph.direct(a, b);
        return Optional.of(new ForeignRelation(pair.a, pair.b, link == null ? Status.UNKNOWN : link.status(),
            link == null ? 0 : link.score()));
    }

    public Optional<FactionId> membership(SettlementId member) {
        return Optional.ofNullable(owners.get(member)).map(s -> new FactionId(s.side.id()));
    }

    public Optional<FactionSnapshot> snapshot(FactionId id, Population population) {
        var state = states.get(PoliticalSide.of(id));
        if (state == null) return Optional.empty();
        long people = 0, land = 0;
        for (var member : state.members) {
            people += population.census(member).total();
            land += registry.territories().count(member);
        }
        return Optional.of(new FactionSnapshot(new FactionView(id, state.capital, state.members),
            state.name, state.color, state.founded, people, land));
    }

    public List<FactionId> firstIds() {
        return states.keySet().stream().limit(10).map(p -> new FactionId(p.id())).toList();
    }

    public Stats stats(long now) {
        return new Stats(states.size(), owners.size(), office.links.size(), due, Math.max(0, now - due), skipped,
            round.phase.name(), round.approved.size() + round.leaving.size() + round.evidence.size()
                + (round.phase == Phase.IDLE ? 0 : 1), refusals, sequence);
    }

    public void publish(Consumer<FactionEvent> listener) {
        if (events.isEmpty()) return;
        var batch = List.copyOf(events);
        events.clear();
        batch.forEach(listener);
    }

    Participant who(PoliticalSide p) {
        return new Participant(p, p.faction() ? states.get(p).name
            : registry.find(new SettlementId(p.id())).orElseThrow().name());
    }

    void emit(Kind kind, Reason reason, long nominal, long now, List<Participant> people, Status before, Status after) {
        sequence = Math.incrementExact(sequence);
        var id = uuid(registry.worldId() + "/faction/event/" + sequence);
        events.add(new FactionEvent(id, registry.worldId(), sequence, nominal, now, kind, people, reason, before, after));
    }

    private void membershipEvent(Kind kind, Reason reason, State state, Collection<SettlementId> members,
                                 long nominal, long now) {
        var people = new ArrayList<Participant>();
        people.add(who(state.side));
        for (var member : members) people.add(who(PoliticalSide.of(member)));
        emit(kind, reason, nominal, now, people, Status.UNKNOWN, Status.UNKNOWN);
    }

    private static UUID uuid(String key) { return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)); }

    private SettlementId capital(State state, Population population) {
        return state.members.stream().min(Comparator.<SettlementId>comparingInt(id -> -population.census(id).total())
            .thenComparingInt(id -> -registry.territories().count(id)).thenComparing(ORDER)).orElseThrow();
    }

    void attach(State state, SettlementId id) {
        if (owners.putIfAbsent(id, state) != null || !state.members.add(id)
                || !dimension(id).equals(dimension(state.capital)) || graph.retired(id)) {
            throw new IllegalArgumentException("Invalid faction member");
        }
        state.adjust(graph.traits(id), 1);
    }

    String dimension(SettlementId id) { return graph.site(id).start().dimensionId(); }

    private void detach(State state, SettlementId member) {
        owners.remove(member);
        state.members.remove(member);
        state.adjust(graph.traits(member), -1);
        discontent.remove(member);
        round.changed.add(PoliticalSide.of(member));
    }

    private void leave(State state, Collection<SettlementId> gone, Reason reason, long nominal, long now,
                       Population population, int interval) {
        var last = state.members.size() - gone.size() < 2 ? List.copyOf(state.members) : List.<SettlementId>of();
        for (var member : gone) {
            detach(state, member);
            if (reason == Reason.VOLUNTARY) pause.put(member, nominal + 4L * interval);
            membershipEvent(Kind.MEMBER_LEFT, reason, state, List.of(member), nominal, now);
        }
        if (state.members.size() < 2) {
            for (var id : List.copyOf(state.members)) detach(state, id);
            office.close(state.side, nominal, now);
            membershipEvent(Kind.DISSOLVED, reason, state, last, nominal, now);
            states.remove(state.side);
            colors.remove(state.color);
            names.remove(state.name);
        } else if (!state.members.contains(state.capital)) {
            var former = state.capital;
            state.capital = capital(state, population);
            membershipEvent(Kind.CAPITAL_CHANGED, reason, state, List.of(former, state.capital), nominal, now);
        }
    }

    void destroyed(SettlementId id, long now, Population population, Predicate<SettlementId> active) {
        var state = owners.get(id);
        if (state != null) {
            var gone = state.members.stream().filter(m -> !active.test(m)).toList();
            leave(state, gone, Reason.DESTROYED, now, now, population, 0);
        }
        office.close(PoliticalSide.of(id), now, now);
        pause.remove(id);
        if (round.phase == Phase.IDLE) round.changed.clear();
    }

    private void admit(Bid bid, long now, Population population, Predicate<SettlementId> active) {
        var pair = bid.pair;
        var a = new SettlementId(pair.a.id());
        var b = bid.sponsor;
        if (round.changed.contains(pair.a) || round.changed.contains(pair.b) || !active.test(a) || !active.test(b)
                || !side(a).equals(pair.a) || !side(b).equals(pair.b)
                || !starts.containsKey(new Pair(a, b))) return;
        round.changed.add(pair.a);
        round.changed.add(pair.b);
        office.close(pair.a, due, now);
        if (pair.b.faction()) {
            var state = owners.get(b);
            attach(state, a);
            membershipEvent(Kind.MEMBER_JOINED, Reason.DECISION, state, List.of(a), due, now);
        } else {
            office.close(pair.b, due, now);
            String key = registry.worldId() + "/state/" + due + "/" + a.value() + "/" + b.value() + "/" + sequence;
            int salt = 0;
            PoliticalSide side;
            do { side = new PoliticalSide(true, uuid(key + "/" + salt++)); } while (states.containsKey(side));
            int rgb = side.id().hashCode() & 0xffffff;
            while (!colors.add(rgb)) rgb = (rgb + 1) & 0xffffff;
            String name = registry.find(a).orElseThrow().name() + " · " + registry.find(b).orElseThrow().name();
            if (!names.add(name)) {
                String base = name;
                int suffix = 2;
                do { name = base + " " + suffix++; } while (!names.add(name));
            }
            var state = new State(side, name, rgb, due, a);
            states.put(side, state);
            attach(state, a);
            attach(state, b);
            state.capital = capital(state, population);
            membershipEvent(Kind.CREATED, Reason.DECISION, state, state.members, due, now);
        }
    }

    private boolean eligible(SettlementId id) {
        return !round.changed.contains(PoliticalSide.of(id)) && pause.getOrDefault(id, 0L) <= due;
    }

    private long age(Pair pair) {
        long start = starts.getOrDefault(pair, Long.MAX_VALUE);
        return due - (start < 0 ? epoch : start);
    }

    private void nominate(Pair direct, int interval) {
        long age = age(direct);
        if (age < 3L * interval) return;
        var a = new SettlementId(direct.a.id());
        var b = new SettlementId(direct.b.id());
        if (owners.containsKey(a)) { var swap = a; a = b; b = swap; }
        if (owners.containsKey(a) || !eligible(a) || !eligible(b)) return;
        var pair = new Pair(side(a), side(b));
        if (cooldown.getOrDefault(pair, 0L) > due) return;
        if (pair.b.faction()) {
            int best = graph.direct(a, b).score();
            for (var other : graph.allies(a, id -> true)) {
                if (other.equals(b) || owners.get(other) != owners.get(b) || !eligible(other)) continue;
                long length = age(new Pair(a, other));
                int score = graph.direct(a, other).score();
                if (length >= 3L * interval && (score > best || score == best &&
                        (length > age || length == age && ORDER.compare(other, b) < 0))) return;
            }
        }
        if (!FactionPolitics.roll(registry.worldId(), pair.a, pair.b, due, 1, 10)) return;
        var bid = new Bid(pair, b, age, 0);
        if (!pair.b.faction()) vote(bid, graph.direct(a, b).score(), interval);
        else {
            round.phase = Phase.VOTE;
            round.voting = bid;
            round.contact = null;
            round.sum = round.count = 0;
        }
    }

    void refuse(Pair pair, long until) {
        cooldown.put(pair, until);
        expires.computeIfAbsent(until, key -> new TreeSet<>()).add(pair);
    }

    private boolean expire(long now) {
        var entry = expires.firstEntry();
        if (entry == null || entry.getKey() > now) return false;
        var iterator = entry.getValue().iterator();
        for (int i = 0; i < PAGE && iterator.hasNext(); i++) {
            cooldown.remove(iterator.next(), entry.getKey());
            iterator.remove();
        }
        if (entry.getValue().isEmpty()) expires.pollFirstEntry();
        return true;
    }

    private void vote(Bid bid, int score, int interval) {
        var p = bid.pair;
        int one = FactionPolitics.support(graph.direct(new SettlementId(p.a.id()), bid.sponsor).score(),
            bid.age, interval, graph.traits(new SettlementId(p.a.id())));
        int two = FactionPolitics.support(score, bid.age, interval, p.b.faction()
            ? states.get(p.b).personality() : graph.traits(bid.sponsor));
        if (FactionPolitics.roll(registry.worldId(), p.a, p.b, due, 2, one)
                && FactionPolitics.roll(registry.worldId(), p.a, p.b, due, 3, two)) {
            round.approved.add(new Bid(p, bid.sponsor, bid.age, one + two));
        } else {
            refusals++;
            refuse(p, due + 3L * interval);
        }
    }

    private void review(SettlementId id) {
        if (!owners.containsKey(id)) return;
        int streak = round.count > 0 && round.sum < -20L * round.count
            ? Math.min(3, 1 + discontent.getOrDefault(id, 0)) : 0;
        if (streak == 0) discontent.remove(id);
        else discontent.put(id, streak);
        if (streak == 3 && FactionPolitics.roll(registry.worldId(), PoliticalSide.of(id), side(id), due,
                4, FactionPolitics.departure(graph.traits(id)))) {
            round.leaving.computeIfAbsent(side(id), k -> new TreeSet<>(ORDER)).add(id);
        }
    }

    // One page of actual contacts. The sole scan of a member-member border belongs to its smaller ID.
    private void page(int interval) {
        boolean voting = round.phase == Phase.VOTE;
        boolean borders = round.phase == Phase.CONTACTS;
        if (!voting && round.member == null) {
            if (owners.isEmpty()) {
                round.phase = borders ? Phase.FOREIGN : Phase.LEAVE;
                return;
            }
            round.member = owners.firstKey();
        }
        var id = voting ? new SettlementId(round.voting.pair.a.id()) : round.member;
        var target = voting ? round.voting.pair.b : side(id);
        for (int i = 0; i < PAGE; i++) {
            var next = graph.nextContact(id, round.contact);
            if (next == null) {
                if (voting) {
                    if (round.count > 0 && side(round.voting.sponsor).equals(target))
                        vote(round.voting, (int) (round.sum / round.count), interval);
                    round.phase = Phase.NOMINATE;
                    round.voting = null;
                } else {
                    if (!borders) review(id);
                    round.member = owners.higherKey(id);
                    if (round.member == null) round.phase = borders ? Phase.FOREIGN : Phase.LEAVE;
                }
                round.contact = null;
                round.sum = round.count = 0;
                return;
            }
            round.contact = next;
            if (graph.retired(next)) continue;
            var other = side(next);
            if (other.equals(target)) {
                if (!borders) {
                    round.sum += graph.direct(id, next).score();
                    round.count++;
                }
            } else if (borders && target.faction() && (!other.faction() || ORDER.compare(id, next) < 0)) {
                round.evidence.computeIfAbsent(new Pair(target, other), k -> new ForeignOffice.Evidence())
                    .add(graph.direct(id, next).score(), id, next, registry);
            }
        }
    }

    boolean ready(long now, long directDue) {
        return office.cleaning() || enabled && due <= now && (round.phase != Phase.IDLE || due <= directDue);
    }

    void step(long now, DiplomacyRules rules, Population population, Predicate<SettlementId> active) {
        if (office.cleaning()) {
            office.cleanup();
            return;
        }
        int interval = rules.interval();
        switch (round.phase) {
            case IDLE -> {
                if (!expire(due)) round.phase = Phase.OPINIONS;
            }
            case OPINIONS, VOTE, CONTACTS -> page(interval);
            case LEAVE -> {
                var entry = round.leaving.pollFirstEntry();
                if (entry == null) round.phase = Phase.NOMINATE;
                else {
                    var state = states.get(entry.getKey());
                    if (state != null) {
                        entry.getValue().retainAll(state.members);
                        if (!entry.getValue().isEmpty())
                            leave(state, entry.getValue(), Reason.VOLUNTARY, due, now, population, interval);
                    }
                }
            }
            case NOMINATE -> {
                var next = round.cursor == null ? starts.firstEntry() : starts.higherEntry(round.cursor);
                if (next == null) {
                    round.cursor = null;
                    round.phase = Phase.ADMIT;
                } else {
                    round.cursor = next.getKey();
                    nominate(round.cursor, interval);
                }
            }
            case ADMIT -> {
                var bid = round.approved.pollFirst();
                if (bid != null) admit(bid, now, population, active);
                else round.phase = Phase.CONTACTS;
            }
            case FOREIGN -> {
                if (!office.advance(round, due, now, rules)) {
                    skipped += (now - due) / interval;
                    due = Math.addExact(now, interval - (now - due) % interval);
                    round = new Round();
                }
            }
        }
    }

    /** Versioned payload within the checksummed politics section. */
    public byte[] save() { return FactionCodec.write(this); }
    public void restore(byte[] bytes) { FactionCodec.read(this, bytes); }
}
