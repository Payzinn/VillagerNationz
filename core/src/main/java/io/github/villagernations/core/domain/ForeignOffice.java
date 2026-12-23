package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.DiplomaticRelationView.Status;
import java.util.*;
import static io.github.villagernations.core.domain.FactionService.*;
import static io.github.villagernations.core.domain.FactionEvent.*;

/** One record per shared border in the contact graph, including nonadjacent contacts. */
final class ForeignOffice {
    static final class Evidence {
        long sum;
        int count, distance = Integer.MAX_VALUE;
        boolean adjacent;

        void add(int score, SettlementId a, SettlementId b, SettlementRegistry registry) {
            sum += score;
            count++;
            var first = registry.diplomacy().site(a);
            var second = registry.diplomacy().site(b);
            distance = Math.min(distance, (int) Math.hypot((double) first.x() - second.x(), (double) first.z() - second.z()));
            if (!adjacent) adjacent = registry.territories().adjacent(a, b);
        }
    }

    private final FactionService service;
    final NavigableMap<Pair, Diplomacy.Link> links = new TreeMap<>();
    private final Map<PoliticalSide, NavigableSet<PoliticalSide>> neighbors = new HashMap<>();
    private final Map<PoliticalSide, NavigableSet<PoliticalSide>> enemies = new HashMap<>();
    private final Map<PoliticalSide, Set<PoliticalSide>> treaties = new HashMap<>();
    private final NavigableSet<PoliticalSide> retired = new TreeSet<>();

    ForeignOffice(FactionService service) { this.service = service; }

    boolean capacity(PoliticalSide p) {
        int direct = p.faction() ? 0 : service.graph.treaties(new SettlementId(p.id()));
        return direct + treaties.getOrDefault(p, Set.of()).size() < Diplomacy.ALLY_LIMIT;
    }

    boolean valid(PoliticalSide p) {
        if (p.faction()) return service.states.containsKey(p);
        var id = new SettlementId(p.id());
        return !service.graph.retired(id) && !service.owners.containsKey(id) && service.graph.personality(id).isPresent();
    }

    private Personality traits(PoliticalSide p) {
        return p.faction() ? service.states.get(p).personality() : service.graph.traits(new SettlementId(p.id()));
    }

    private void index(PoliticalSide p, PoliticalSide other, Diplomacy.Link link) {
        var row = neighbors.computeIfAbsent(p, k -> new TreeSet<>());
        if (link == null) row.remove(other);
        else row.add(other);
        if (link != null && link.allied()) treaties.computeIfAbsent(p, k -> new TreeSet<>()).add(other);
        else if (treaties.containsKey(p)) treaties.get(p).remove(other);
        if (link != null && link.status() == Status.HOSTILE) enemies.computeIfAbsent(p, k -> new TreeSet<>()).add(other);
        else if (enemies.containsKey(p)) enemies.get(p).remove(other);
    }

    void put(Pair pair, Diplomacy.Link link) {
        if (link == null) links.remove(pair);
        else links.put(pair, link);
        index(pair.a(), pair.b(), link);
        index(pair.b(), pair.a(), link);
    }

    // Only treaties require events (at most eight). Unreachable rows are pruned in bounded pages.
    void close(PoliticalSide p, long due, long tick) {
        for (var other : List.copyOf(treaties.getOrDefault(p, Set.of()))) {
            var pair = new Pair(p, other);
            put(pair, null);
            transition(pair, Kind.ALLIANCE_BROKEN, Reason.REPRESENTATION, due, tick, Status.ALLIED, Status.UNKNOWN);
        }
        if (neighbors.containsKey(p)) retired.add(p);
    }

    boolean cleaning() { return !retired.isEmpty(); }

    void cleanup() {
        var p = retired.first();
        var row = neighbors.get(p);
        for (int i = 0; i < PAGE && !row.isEmpty(); i++) put(new Pair(p, row.first()), null);
        if (row.isEmpty()) {
            neighbors.remove(p);
            treaties.remove(p);
            enemies.remove(p);
            retired.remove(p);
        }
    }

    private void transition(Pair pair, Kind kind, Reason reason, long due, long now, Status before, Status after) {
        service.emit(kind, reason, due, now, List.of(service.who(pair.a()), service.who(pair.b())), before, after);
    }

    private boolean hostile(PoliticalSide a, PoliticalSide b) {
        if (!a.faction() && !b.faction()) {
            var local = service.graph.direct(new SettlementId(a.id()), new SettlementId(b.id()));
            return local != null && local.status() == Status.HOSTILE;
        }
        return enemies.containsKey(a) && enemies.get(a).contains(b);
    }

    boolean advance(Round round, long due, long now, DiplomacyRules rules) {
        var entry = round.evidence.firstEntry();
        if (entry == null) return false;
        var pair = entry.getKey();
        var e = entry.getValue();
        var a = pair.a();
        var b = pair.b();
        if (!valid(a) || !valid(b)) {
            round.evidence.pollFirstEntry();
            round.enemy = null;
            return true;
        }
        var threats = enemies.get(b); // The second side is always a faction.
        boolean common = false;
        for (int i = 0; threats != null && !threats.isEmpty(); i++) {
            if (i == PAGE) return true;
            var id = round.enemy == null ? threats.first() : threats.higher(round.enemy);
            if (id == null) break;
            round.enemy = id;
            if (!id.equals(a) && hostile(a, id)) {
                common = true;
                break;
            }
        }
        round.enemy = null;
        round.evidence.pollFirstEntry();
        var old = links.get(pair);
        if (old == null) {
            put(pair, new Diplomacy.Link((int) (e.sum / e.count), false, false, 0, 0));
            return true;
        }
        var context = new Politics.Context(traits(a), traits(b), e.distance, e.adjacent, common, old.score(),
            old.allied(), old.refusals(), old.converged() && !old.allied());
        var decision = Politics.decide(context, rules, FactionPolitics.seed(service.registry.worldId(), a, b, due, 5),
            due >= old.unlock(), capacity(a) && capacity(b));
        boolean allied = old.allied();
        int refusals = old.refusals();
        long unlock = old.unlock();
        Kind kind = Kind.STATUS_CHANGED;
        switch (decision.result()) {
            case FORMED -> {
                kind = Kind.ALLIANCE_FORMED;
                allied = true;
                refusals = 0;
                unlock = due + (long) rules.treatyCycles() * rules.interval();
            }
            case BROKEN -> {
                kind = Kind.ALLIANCE_BROKEN;
                allied = false;
                unlock = due + (long) rules.treatyCycles() * rules.interval();
            }
            case REFUSED -> {
                kind = Kind.ALLIANCE_REFUSED;
                refusals = Math.min(8, refusals + 1);
                unlock = due + (long) (rules.refusalCycles() + refusals) * rules.interval();
            }
            case NONE -> { }
        }
        var next = new Diplomacy.Link(decision.score(), allied, allied || old.converged(), refusals, unlock);
        put(pair, next);
        if (kind != Kind.STATUS_CHANGED || old.status() != next.status())
            transition(pair, kind, Reason.DECISION, due, now, old.status(), next.status());
        return true;
    }
}
