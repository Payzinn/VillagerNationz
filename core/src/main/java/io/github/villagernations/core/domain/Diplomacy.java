package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import io.github.villagernations.api.model.DiplomaticRelationView.Status;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.*;
import static io.github.villagernations.core.domain.ContactIndex.ORDER;
import static io.github.villagernations.core.domain.DiplomaticEvent.Kind;

/** World-local sparse graph. Only the smaller UUID owns an edge and schedules its decisions. */
public final class Diplomacy {
    public static final int ALLY_LIMIT = 8;
    static final int STORED_ALLY_LIMIT = 8;
    public static final int MAX_ALIGNMENTS = 16;
    private static final int ARCHIVE_PAGE = 16;
    public static final int BATCH = 32;
    private static final int RELATIONS_PER_CYCLE = 8;
    private static final int ENEMIES_PER_STEP = 16;

    public record Scan(int cell, Optional<SettlementId> after) {
        static final Scan START = new Scan(0, Optional.empty());
        boolean done() { return cell == ContactIndex.CELLS; }
        public Scan {
            if (cell < 0 || cell > ContactIndex.CELLS || cell == ContactIndex.CELLS && after.isPresent()) {
                throw new IllegalArgumentException("Invalid contact cursor");
            }
        }
    }

    public record Schedule(long due, int round, int radius, Scan scan, Scan mission,
                           Optional<SettlementId> last, int reviewed, Optional<SettlementId> enemy) {
        public Schedule {
            if (due < 0 || round < 0 || radius < 0 || radius > DiplomacyRules.MAX_RADIUS
                    || reviewed < 0 || reviewed >= RELATIONS_PER_CYCLE) {
                throw new IllegalArgumentException("Invalid diplomatic schedule");
            }
        }
    }

    public record Link(int score, boolean allied, boolean converged, int refusals, long unlock) {
        static final Link NEW = new Link(0, false, false, 0, 0);
        public Status status() { return Politics.status(score, allied); }
        public Link {
            if (score < -100 || score > 100 || allied && !converged || refusals < 0 || refusals > 8 || unlock < 0) {
                throw new IllegalArgumentException("Invalid diplomatic link");
            }
        }
    }

    public record Pending(SettlementId first, SettlementId second, long tick, UUID token, long sequence,
                          int left, int right, int cursor, Set<PlayerId> advanced) {
        public Pending {
            advanced = Set.copyOf(advanced);
            if (tick < 0 || sequence < 1 || ORDER.compare(first, second) >= 0
                    || left < 0 || right < 0 || cursor < 0 || cursor > Math.addExact(left, right)) {
                throw new IllegalArgumentException("Invalid alignment cursor");
            }
        }
    }

    public record Totals(long sequence, long contacts, long decisions, long formed, long refused, long broken) {
        public Totals {
            if (contacts < 0 || formed < 0 || refused < 0 || broken < 0 || broken > formed
                    || decisions < 0 || sequence < 0 || sequence < Math.addExact(Math.addExact(contacts, formed),
                    Math.addExact(refused, broken))) throw new IllegalArgumentException("Invalid diplomacy counters");
        }
    }
    public record Progress(List<Pending> jobs, boolean alignmentTurn, long skipped, Set<SettlementId> retired) {
        public Progress {
            jobs = List.copyOf(jobs);
            retired = Set.copyOf(retired);
            if (jobs.size() > MAX_ALIGNMENTS || jobs.isEmpty() && alignmentTurn || skipped < 0) {
                throw new IllegalArgumentException("Invalid diplomatic progress");
            }
        }
    }

    public record Diagnostics(Totals totals, int queued, long next, int centers, int retired,
                              int overdue, long lateness, long skipped, int alignments, long remaining) {
        public boolean aligning() { return alignments > 0; }
    }

    private static final class Node {
        final SettlementId id;
        final String name;
        final SettlementDetails site;
        final Personality traits;
        final NavigableMap<SettlementId, Link> links = new TreeMap<>(ORDER);
        final NavigableSet<SettlementId> incoming = new TreeSet<>(ORDER);
        final Map<SettlementId, Link> archive = new TreeMap<>(ORDER);
        final NavigableSet<SettlementId> allies = new TreeSet<>(ORDER);
        final NavigableSet<SettlementId> enemies = new TreeSet<>(ORDER);
        long due;
        int round, radius, reviewed;
        Scan scan = Scan.START, mission = Scan.START;
        SettlementId last, enemy;

        Node(SettlementView view, SettlementDetails site) {
            id = view.id();
            name = view.name();
            this.site = site;
            traits = Politics.traits(site.personalitySeed());
            due = site.foundedAtTick();
        }

        Schedule save() {
            return new Schedule(due, round, radius, scan, mission, Optional.ofNullable(last),
                reviewed, Optional.ofNullable(enemy));
        }

        void restore(Schedule row) {
            due = row.due;
            round = row.round;
            radius = row.radius;
            scan = row.scan;
            mission = row.mission;
            last = row.last.orElse(null);
            reviewed = row.reviewed;
            enemy = row.enemy.orElse(null);
        }

        SimulationScheduler.Task task() { return new SimulationScheduler.Task(due, id, round); }

        void next(int interval, long now) {
            // Keep the original phase. On a missed deadline skip whole intervals, never replay a backlog.
            due = Math.addExact(now, interval - (now - due) % interval);
            round = reviewed = 0;
            enemy = null;
        }
    }

    private final SettlementRegistry registry;
    private final Map<SettlementId, Node> nodes = new HashMap<>();
    private final ContactIndex contacts = new ContactIndex();
    private SimulationScheduler queue = new SimulationScheduler();
    private long sequence, known, decisions, formed, refused, broken;
    private final Deque<AllianceAlignment> jobs = new ArrayDeque<>();
    private boolean alignmentTurn;
    private AllianceAlignment draining;
    private long skipped;
    private final Set<SettlementId> retired = new HashSet<>();
    private final Deque<Node> cleanup = new ArrayDeque<>();

    private final FactionService factions;

    Diplomacy(SettlementRegistry registry) {
        this.registry = registry;
        factions = new FactionService(registry, this);
    }

    public FactionService factions() { return factions; }

    SettlementDetails site(SettlementId id) { return require(id).site; }
    Personality traits(SettlementId id) { return require(id).traits; }
    int treaties(SettlementId id) { return require(id).allies.size(); }
    Link direct(SettlementId a, SettlementId b) {
        return ORDER.compare(a, b) < 0 ? require(a).links.get(b) : require(b).links.get(a);
    }

    // Incoming IDs precede all outgoing IDs, so a single inclusive-free cursor covers both.
    SettlementId nextContact(SettlementId id, SettlementId after) {
        var node = require(id);
        var incoming = after == null ? node.incoming.ceiling(MIN) : node.incoming.higher(after);
        if (incoming != null) return incoming;
        return after == null ? node.links.ceilingKey(MIN) : node.links.higherKey(after);
    }

    private static final SettlementId MIN = new SettlementId(new UUID(Long.MIN_VALUE, Long.MIN_VALUE));

    void register(SettlementView view, SettlementDetails details) {
        var node = new Node(view, details);
        nodes.put(node.id, node);
        contacts.add(details, node.id);
        queue.schedule(node.task());
    }

    public boolean ready(long now) { return !jobs.isEmpty() || !cleanup.isEmpty() || queue.next() <= now || factions.ready(now, queue.next()); }

    public Diagnostics diagnostics() { return diagnostics(0); }

    public Diagnostics diagnostics(long now) {
        return new Diagnostics(new Totals(sequence, known, decisions, formed, refused, broken),
            queue.size(), queue.next(), nodes.size(), retired.size(), queue.overdue(now),
            Math.max(0, now - queue.next()), skipped, jobs.size(),
            jobs.stream().mapToLong(AllianceAlignment::remaining).sum());
    }

    public Progress progress() {
        return new Progress(jobs.stream().map(AllianceAlignment::save).toList(), alignmentTurn, skipped, retired);
    }

    public boolean retired(SettlementId id) { return retired.contains(id); }
    public Schedule schedule(SettlementId id) { return require(id).save(); }
    public Optional<Personality> personality(SettlementId id) {
        return Optional.ofNullable(nodes.get(id)).map(n -> n.traits);
    }

    private Node require(SettlementId id) {
        var node = nodes.get(id);
        if (node == null) throw new IllegalArgumentException("Missing settlement center");
        return node;
    }

    public Optional<DiplomaticRelationView> relation(SettlementId a, SettlementId b, Predicate<SettlementId> active) {
        int order = ORDER.compare(a, b);
        if (order == 0) throw new IllegalArgumentException("Self relation");
        if (!nodes.containsKey(a) || !nodes.containsKey(b)) return Optional.empty();
        var first = order < 0 ? a : b;
        var second = order < 0 ? b : a;
        var link = active.test(first) && active.test(second) ? require(first).links.get(second) : null;
        return Optional.of(link == null ? new DiplomaticRelationView(first, second, Status.UNKNOWN)
            : new DiplomaticRelationView(first, second, link.status(), link.score));
    }

    public List<SettlementId> allies(SettlementId id, Predicate<SettlementId> active) {
        var node = nodes.get(id);
        return node == null || !active.test(id) ? List.of() : node.allies.stream().filter(active).toList();
    }

    public void visitLinks(SettlementId id, BiConsumer<SettlementId, Link> visitor) {
        var node = require(id);
        node.links.forEach(visitor);
        node.archive.forEach(visitor);
    }

    public int linkCount(SettlementId id) { return require(id).links.size() + require(id).archive.size(); }

    public void restoreLink(SettlementId first, SettlementId second, Link link) {
        var a = require(first);
        var b = require(second);
        if (ORDER.compare(first, second) >= 0 || (a.links.containsKey(second) || a.archive.containsKey(second))
                || !a.site.start().dimensionId().equals(b.site.start().dimensionId())) {
            throw new IllegalArgumentException("Noncanonical or duplicate relation");
        }
        put(a, b, link);
        if (link.allied) factions.treaty(first, second, -1);
        known++;
    }

    public void restore(Map<SettlementId, Schedule> schedules, Totals totals, Progress progress) {
        if (!schedules.keySet().equals(nodes.keySet()) || known != totals.contacts
                || nodes.values().stream().mapToLong(n -> n.allies.size()).sum() != 2 * (totals.formed - totals.broken)) {
            throw new IllegalArgumentException("Inconsistent diplomacy graph");
        }
        queue = new SimulationScheduler();
        schedules.forEach((id, row) -> {
            var node = require(id);
            row.enemy.ifPresent(this::require);
            if (!contacts.matches(node.site, row.scan) || !contacts.matches(node.site, row.mission)
                    || row.round == Integer.MAX_VALUE || row.due < node.site.foundedAtTick()
                    || row.last.isPresent() && !node.links.containsKey(row.last.get())) {
                throw new IllegalArgumentException("Invalid political cursor");
            }
            node.restore(row);
            queue.schedule(node.task());
        });
        sequence = totals.sequence;
        decisions = totals.decisions;
        formed = totals.formed;
        refused = totals.refused;
        broken = totals.broken;
        skipped = progress.skipped;
        alignmentTurn = progress.alignmentTurn;
        long previous = 0;
        var pairs = new HashSet<List<SettlementId>>();
        for (var row : progress.jobs) {
            var link = require(row.first).links.get(row.second);
            if (link == null || !link.converged || row.sequence <= previous || row.sequence > sequence
                    || !eventId(row.sequence).equals(row.token) || row.cursor != 0 && dependsOnEarlier(row.first, row.second)
                    || !pairs.add(List.of(row.first, row.second))) {
                throw new IllegalArgumentException("Orphan alliance alignment");
            }
            // The final event proves this is still the exact treaty which started the adjustment.
            // Earlier jobs may have survived a break and a new treaty between the same partners.
            if (link.allied && row.sequence == sequence) factions.treaty(row.first, row.second, row.tick);
            jobs.addLast(new AllianceAlignment(row, registry.reputation()));
            previous = row.sequence;
        }
        // All cursor checks use the complete historical graph. Derived indexes omit retired centers.
        for (var id : progress.retired) {
            var node = require(id);
            if (!node.allies.isEmpty()) throw new IllegalArgumentException("Retired treaty");
            deactivate(node);
        }
        while (!cleanup.isEmpty()) archivePage();
    }

    private static void put(Node a, Node b, Link link) {
        var old = a.links.put(b.id, link);
        if (old == null) b.incoming.add(a.id);
        if (link.allied) {
            a.allies.add(b.id);
            b.allies.add(a.id);
            if (a.allies.size() > STORED_ALLY_LIMIT || b.allies.size() > STORED_ALLY_LIMIT) {
                throw new IllegalArgumentException("Too many active treaties");
            }
        } else if (old != null && old.allied) {
            a.allies.remove(b.id);
            b.allies.remove(a.id);
        }
        if (link.status() == Status.HOSTILE) {
            a.enemies.add(b.id);
            b.enemies.add(a.id);
        } else if (old != null && old.status() == Status.HOSTILE) {
            a.enemies.remove(b.id);
            b.enemies.remove(a.id);
        }
    }

    private UUID eventId(long number) {
        return UUID.nameUUIDFromBytes((registry.worldId() + "/diplomacy/" + number).getBytes(StandardCharsets.UTF_8));
    }

    private DiplomaticEvent event(Node a, Node b, long tick, Kind kind, Status before, Status after,
                                  NpcId envoy, SettlementId initiator) {
        sequence = Math.incrementExact(sequence);
        return new DiplomaticEvent(eventId(sequence), sequence, tick, kind, a.id, a.name, b.id, b.name,
            before, after, Optional.ofNullable(envoy), Optional.ofNullable(initiator));
    }

    public boolean beforeAction(PlayerId player) {
        if (jobs.isEmpty()) return false;
        var created = new HashSet<SettlementId>();
        boolean changed = false;
        for (var job : jobs) changed |= job.resolve(registry.reputation(), player, created);
        return changed;
    }

    public void distribute(Reputation.Changed change, DiplomacyRules rules, Predicate<SettlementId> active) {
        var source = change.action();
        var from = source.pair().settlement();
        var members = factions.sharingGroup(from);
        var recipients = new TreeSet<SettlementId>(ORDER);
        recipients.addAll(allies(from, active));
        recipients.addAll(members);
        recipients.remove(from);
        for (var ally : recipients) {
            if (!active.test(ally)) continue;
            var rate = members.contains(ally) ? OptionalInt.of(factions.share()) : OptionalInt.empty();
            int units = (change.after() - change.before()) * rules.transferPercent(rate);
            var pair = new Reputation.Pair(source.pair().player(), ally);
            registry.reputation().receive(pair, units, source.tick(), source.id());
        }
    }

    private static double distance(Node a, Node b) {
        return Math.hypot((double) a.site.x() - b.site.x(), (double) a.site.z() - b.site.z());
    }

    private boolean meet(Node from, Node to, NpcId envoy, Consumer<DiplomaticEvent> events) {
        var a = ORDER.compare(from.id, to.id) < 0 ? from : to;
        var b = a == from ? to : from;
        if (a.links.containsKey(b.id)) return false;
        put(a, b, Link.NEW);
        known++;
        events.accept(event(a, b, from.due, Kind.CONTACT, Status.UNKNOWN, Status.NEUTRAL, envoy,
            envoy == null ? null : from.id));
        return true;
    }

    private void discover(Node node, Predicate<SettlementId> active, Consumer<DiplomaticEvent> events) {
        node.scan = contacts.advance(node.site, node.scan, id -> {
            var other = require(id);
            if (!id.equals(node.id) && other.site.foundedAtTick() <= node.due
                    && distance(node, other) <= node.radius && active.test(id)) {
                meet(node, other, null, events);
            }
            return false;
        });
    }

    private void mission(Node node, Population population, DiplomacyRules rules,
                         Predicate<SettlementId> active, Consumer<DiplomaticEvent> events) {
        var envoy = population.envoy(node.id);
        if (envoy.isEmpty()) return;
        var random = new SplittableRandom(Politics.seed(node.id, node.id, node.due));
        int chance = Math.max(1, Math.min(99, rules.mission() + (node.traits.openness() - node.traits.caution()) / 4));
        if (random.nextInt(100) >= chance) return;
        node.mission = contacts.advance(node.site, node.mission.done() ? Scan.START : node.mission, id -> {
            var other = require(id);
            double distance = distance(node, other);
            return distance > node.radius && distance <= 2 * node.radius && other.site.foundedAtTick() <= node.due
                && active.test(id) && meet(node, other, envoy.get(), events);
        });
    }

    private void decide(Node a, Node b, Link old, boolean enemy, DiplomacyRules rules,
                        Consumer<DiplomaticEvent> events) {
        var context = new Politics.Context(a.traits, b.traits, (int) distance(a, b),
            registry.territories().adjacent(a.id, b.id), enemy, old.score, old.allied, old.refusals, old.converged && !old.allied);
        var decision = Politics.decide(context, rules, Politics.seed(a.id, b.id, a.due), a.due >= old.unlock,
            factions.permits(a.id, b.id, rules.allyLimit()));
        decisions++;
        boolean allied = old.allied;
        int refusals = old.refusals;
        long unlock = old.unlock;
        Kind kind = Kind.STATUS;
        switch (decision.result()) {
            case FORMED -> {
                kind = Kind.FORMED;
                allied = true;
                formed++;
                refusals = 0;
                unlock = a.due + (long) rules.treatyCycles() * rules.interval();
            }
            case BROKEN -> {
                kind = Kind.BROKEN;
                allied = false;
                broken++;
                unlock = a.due + (long) rules.treatyCycles() * rules.interval();
            }
            case REFUSED -> {
                kind = Kind.REFUSED;
                refused++;
                refusals = Math.min(8, refusals + 1);
                unlock = a.due + (long) (rules.refusalCycles() + refusals) * rules.interval();
            }
            case NONE -> { /* Drift alone can change a political status. */ }
        }
        var link = new Link(decision.score(), allied, old.converged || allied, refusals, unlock);
        put(a, b, link);
        if (old.allied != allied) {
            if (allied) factions.treaty(a.id, b.id, a.due);
            else factions.endTreaty(a.id, b.id);
        }
        if (kind == Kind.STATUS && link.status() == old.status()) return;
        var initiator = kind == Kind.STATUS ? null : decision.firstProposes() ? a.id : b.id;
        var committed = event(a, b, a.due, kind, old.status(), link.status(), null, initiator);
        if (allied && !old.converged) {
            var ledger = registry.reputation();
            // Even two empty prefixes may inherit rows from an earlier overlapping job.
            if (ledger.count(a.id) != 0 || ledger.count(b.id) != 0 || dependsOnEarlier(a.id, b.id)) {
                jobs.addLast(new AllianceAlignment(new Pending(a.id, b.id, a.due, committed.eventId(), sequence,
                    ledger.count(a.id), ledger.count(b.id), 0, Set.of()), ledger));
                alignmentTurn = true;
            }
        }
        events.accept(committed);
    }

    private void deactivate(Node node) {
        retired.add(node.id);
        queue.cancel(node.task());
        contacts.remove(node.site, node.id);
        cleanup.addLast(node);
    }

    /** Unlink bounded pages before resuming the political cursor. Scores and latches remain canonical. */
    private void archivePage() {
        var node = cleanup.getFirst();
        for (int i = 0; i < ARCHIVE_PAGE; i++) {
            if (node.incoming.isEmpty() && node.links.isEmpty()) {
                cleanup.removeFirst();
                return;
            }
            var a = node.incoming.isEmpty() ? node : require(node.incoming.first());
            var b = a == node ? require(a.links.firstKey()) : node;
            a.archive.put(b.id, a.links.remove(b.id));
            b.incoming.remove(a.id);
            a.enemies.remove(b.id);
            b.enemies.remove(a.id);
        }
    }

    private void retire(Node node, long now, Consumer<DiplomaticEvent> events) {
        deactivate(node);
        // Historical scores and the one-time alignment latch survive the loss of a partner.
        for (var id : List.copyOf(node.allies)) {
            var a = ORDER.compare(node.id, id) < 0 ? node : require(id);
            var b = a == node ? require(id) : node;
            var old = a.links.get(b.id);
            var link = new Link(old.score, false, true, old.refusals, old.unlock);
            put(a, b, link);
            factions.endTreaty(a.id, b.id);
            broken++;
            events.accept(event(a, b, now, Kind.BROKEN, Status.ALLIED, link.status(), null, null));
        }
    }

    private void step(Node node, long now, DiplomacyRules rules, Population population,
                      Predicate<SettlementId> active, Consumer<DiplomaticEvent> events) {
        if (node.radius != rules.radius()) {
            node.radius = rules.radius();
            node.scan = node.mission = Scan.START;
        }
        if (!node.scan.done()) {
            discover(node, active, events);
            if (node.scan.done()) node.next(rules.interval(), now);
            else node.round++;
            return;
        }
        if (node.round++ == 0) mission(node, population, rules, active, events);
        var entry = node.last == null ? node.links.firstEntry() : node.links.higherEntry(node.last);
        if (entry == null) {
            node.last = null;
            node.next(rules.interval(), now);
            return;
        }
        var other = require(entry.getKey());
        if (active.test(other.id)) {
            boolean common = false;
            if (!other.enemies.isEmpty() && !node.enemies.isEmpty()) {
                for (int i = 0; i < ENEMIES_PER_STEP; i++) {
                    var id = node.enemy == null ? node.enemies.first() : node.enemies.higher(node.enemy);
                    if (id == null) break;
                    node.enemy = id;
                    if (other.enemies.contains(id) && active.test(id)) {
                        common = true;
                        break;
                    }
                    if (i == ENEMIES_PER_STEP - 1) return;
                }
            }
            decide(node, other, entry.getValue(), common, rules, events);
        }
        node.enemy = null;
        node.last = other.id;
        if (active.test(other.id)) node.reviewed++;
        if (node.links.higherKey(node.last) == null) node.last = null;
        if (node.last == null || node.reviewed >= RELATIONS_PER_CYCLE) node.next(rules.interval(), now);
    }

    private boolean dependsOnEarlier(SettlementId a, SettlementId b) {
        for (var job : jobs) if (job.touches(a) || job.touches(b)) return true;
        return false;
    }

    /**
     * At capacity finish the shortest independent prefix to reopen admission. A later
     * cursor cannot finish ahead of any job that might still add rows to either side.
     * The choice is derivable after a restart: only the selected length decreases.
     */
    private AllianceAlignment shortestIndependent() {
        var best = jobs.getFirst();
        outer: for (var candidate : jobs) {
            if (candidate.remaining() >= best.remaining()) continue;
            for (var earlier : jobs) {
                if (earlier == candidate) break;
                if (candidate.overlaps(earlier)) continue outer;
            }
            best = candidate;
        }
        return best;
    }

    private void advanceAlignment(Consumer<PlayerId> aligned) {
        // Every appointment grants the oldest job one step, even under sustained pressure.
        if (!alignmentTurn && jobs.size() == MAX_ALIGNMENTS && draining == null) {
            draining = shortestIndependent();
        }
        var job = draining == null ? jobs.getFirst() : draining;
        if (job.remaining() > 0) {
            var player = job.next(registry.reputation());
            if (beforeAction(player)) aligned.accept(player);
            job.advance(player);
        }
        if (job.remaining() == 0) {
            jobs.remove(job);
            draining = null;
        }
        alignmentTurn = false;
    }

    /**
     * Politics reads the graph, never a partially applied player score. Preserve its total
     * order, alternating one appointment with one player even across single-step ticks.
     * The bounded window applies backpressure only while all slots are occupied.
     */
    public int tick(long now, DiplomacyRules rules, Population population, long grace,
                    Predicate<SettlementId> active, Consumer<DiplomaticEvent> events,
                    Consumer<PlayerId> aligned, BooleanSupplier timeLeft) {
        return tick(now, rules, population, grace, active, events, aligned, timeLeft, BATCH);
    }

    public int tick(long now, DiplomacyRules rules, Population population, long grace,
                    Predicate<SettlementId> active, Consumer<DiplomaticEvent> events,
                    Consumer<PlayerId> aligned, BooleanSupplier timeLeft, int budget) {
        int work = 0;
        while (work < Math.min(budget, BATCH) && (work == 0 || timeLeft.getAsBoolean())) {
            var expired = population.pollDestroyed(now, grace);
            if (expired != null) {
                var node = nodes.get(expired);
                if (node != null && !retired.contains(expired)) {
                    factions.destroyed(expired, now, population, active);
                    retire(node, now, events);
                }
            } else if (!jobs.isEmpty() && (alignmentTurn || jobs.size() == MAX_ALIGNMENTS
                    || cleanup.isEmpty() && queue.next() > now)) {
                advanceAlignment(aligned);
            } else if (!cleanup.isEmpty()) {
                archivePage();
                alignmentTurn = !jobs.isEmpty();
            } else {
                if (factions.ready(now, queue.next())) {
                    factions.step(now, rules, population, active);
                    alignmentTurn = !jobs.isEmpty();
                    work++;
                    continue;
                }
                var task = queue.poll(now);
                if (task == null) break;
                var node = require(task.id());
                step(node, now, rules, population, active, events);
                if (node.due != task.due()) skipped += (now - task.due()) / rules.interval();
                queue.schedule(node.task());
                alignmentTurn = !jobs.isEmpty();
            }
            work++;
        }
        return work;
    }
}
