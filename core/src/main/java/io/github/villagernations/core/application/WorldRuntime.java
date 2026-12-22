package io.github.villagernations.core.application;

import io.github.villagernations.api.VillagerNationsApi;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.SettlementRegistered;
import io.github.villagernations.core.domain.SettlementRegistry;
import io.github.villagernations.core.domain.VillageSite;
import io.github.villagernations.core.domain.Population;
import io.github.villagernations.core.domain.Founding;
import io.github.villagernations.core.domain.Reputation;
import io.github.villagernations.core.domain.Diplomacy;
import io.github.villagernations.core.domain.DiplomacyRules;
import io.github.villagernations.core.domain.DiplomaticEvent;
import io.github.villagernations.core.domain.ReputationRules;
import io.github.villagernations.core.domain.Territories;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Consumer;
import io.github.villagernations.core.domain.DomainError;
import io.github.villagernations.core.port.WorldRepository;
import io.github.villagernations.core.validation.RegistryValidation;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/** One session per server. No cached copy of repository state and no persisted debug flag. */
public final class WorldRuntime implements AutoCloseable {
    private final Thread owner = Thread.currentThread();
    private final Queries queries = new Queries(this);

    /** Detach the entire session, including its owner thread and bound server callbacks. */
    private static final class Queries implements VillagerNationsApi {
        private WorldRuntime session;

        Queries(WorldRuntime session) { this.session = session; }

        private WorldRuntime runtime() {
            if (session == null) throw new IllegalStateException("Server stopped");
            return session;
        }

        private SettlementRegistry registry() { return runtime().registry(); }
        private Population populationStore() { return runtime().populationStore(); }

        public Optional<DiplomaticRelationView> relation(SettlementId a, SettlementId b) {
            return registry().diplomacy().relation(a, b, runtime()::active);
        }
        public List<SettlementId> allies(SettlementId id) {
            return registry().diplomacy().allies(id, runtime()::active);
        }
        public Optional<Personality> personality(SettlementId id) {
            return registry().diplomacy().personality(id);
        }
        public Optional<Standing> reputation(PlayerId player, SettlementId id) {
            var pair = new Reputation.Pair(player, id);
            return settlement(id).map(v -> registry().reputation().view(pair, runtime().rules.get()));
        }
        public Optional<TerritoryView> owner(ChunkKey key) { return registry().territories().owner(key); }
        public List<ChunkKey> territory(SettlementId id) { return registry().territories().land(id); }
        public Optional<NpcView> npc(NpcId id) { return populationStore().find(id); }
        public Optional<NpcView> representation(UUID id) { return populationStore().entity(id); }
        public List<NpcId> members(SettlementId id) { return populationStore().members(id); }
        public Optional<PopulationView> population(SettlementId id) {
            return settlement(id).map(row -> populationStore().census(id));
        }
        public WorldSnapshot snapshot() { return registry().snapshot(); }
        public Optional<SettlementView> settlement(SettlementId id) { return registry().find(id); }
        public List<SettlementView> centeredIn(ChunkKey chunk) { return registry().centeredIn(chunk); }
    }
    private final LongSupplier gameTime;
    private final Consumer<SettlementRegistered> events;
    private final Supplier<ReputationRules> rules;
    private final Consumer<Reputation.Changed> changes;
    private Supplier<DiplomacyRules> politics = () -> DiplomacyRules.DEFAULT;
    private LongSupplier grace = () -> 24000L;
    private Consumer<DiplomaticEvent> diplomaticEvents = ignored -> {};
    private Consumer<PlayerId> alignmentListener = ignored -> {};
    private WorldRepository repository;
    private boolean debug;

    public WorldRuntime(WorldRepository repository, LongSupplier gameTime, Supplier<UUID> ids) {
        this(repository, gameTime, ids, event -> {});
    }

    public WorldRuntime(WorldRepository repository, LongSupplier gameTime, Supplier<UUID> ids,
                        Consumer<SettlementRegistered> events) {
        this(repository, gameTime, ids, events, () -> ReputationRules.DEFAULT, change -> {});
    }

    public WorldRuntime(WorldRepository repository, LongSupplier gameTime, Supplier<UUID> ids,
                        Consumer<SettlementRegistered> events, Supplier<ReputationRules> rules,
                        Consumer<Reputation.Changed> changes) {
        this.rules = Objects.requireNonNull(rules);
        this.changes = Objects.requireNonNull(changes);
        this.events = Objects.requireNonNull(events);
        this.repository = Objects.requireNonNull(repository);
        this.gameTime = Objects.requireNonNull(gameTime);
        Objects.requireNonNull(ids);
        repository.load().ifPresentOrElse(RegistryValidation::requireValid,
            () -> repository.save(new WorldSnapshot(ids.get(), gameTime.getAsLong(), List.of())));
    }

    /** RFC 4122 version 4 IDs from an injected source, reproducible with a seeded generator. */
    public static Supplier<UUID> randomIds(RandomGenerator random) {
        Objects.requireNonNull(random);
        return () -> new UUID((random.nextLong() & 0xffffffffffff0fffL) | 0x4000L,
            (random.nextLong() & 0x3fffffffffffffffL) | 0x8000000000000000L);
    }

    public VillagerNationsApi queries() {
        checkActive();
        return queries;
    }

    private SettlementRegistry registry() {
        checkActive();
        return repository.registry().orElseThrow(() -> new IllegalStateException("Registry missing"));
    }

    /** Internal server adapter access, never exposed by the query facade. */
    public Population populationStore() {
        checkActive();
        return repository.population();
    }

    private boolean active(SettlementId id) {
        return !registry().diplomacy().retired(id)
            && populationStore().census(id).status(tick(), grace.getAsLong()) != PopulationView.Status.DESTROYED;
    }

    public void configureDiplomacy(Supplier<DiplomacyRules> policy, LongSupplier graceTicks,
                                    Consumer<DiplomaticEvent> history) {
        checkActive();
        politics = Objects.requireNonNull(policy);
        grace = Objects.requireNonNull(graceTicks);
        diplomaticEvents = Objects.requireNonNull(history);
    }

    /** Notify the server adapter after a player's first-treaty adjustment has been committed. */
    public void onAlignment(Consumer<PlayerId> listener) {
        checkActive();
        alignmentListener = Objects.requireNonNull(listener);
    }

    public Diplomacy.Diagnostics diplomacyStats() { return registry().diplomacy().diagnostics(tick()); }
    public long nextDiplomacy(SettlementId id) {
        var graph = registry().diplomacy();
        return graph.retired(id) ? Long.MAX_VALUE : graph.schedule(id).due();
    }

    public int updateDiplomacy(BooleanSupplier timeLeft) {
        var graph = registry().diplomacy();
        long now = tick();
        long delay = grace.getAsLong();
        if (!graph.ready(now) && !populationStore().destructionDue(now, delay)) return 0;
        var committed = new java.util.ArrayList<DiplomaticEvent>();
        var aligned = new java.util.ArrayList<PlayerId>();
        int work = graph.tick(now, politics.get(), populationStore(), delay, this::active, committed::add, aligned::add, timeLeft);
        if (work > 0) repository.markChanged(WorldRepository.Change.DIPLOMACY);
        aligned.forEach(alignmentListener);
        committed.forEach(diplomaticEvents);
        return work;
    }

    /** Only the authoritative adapter submits actions. There is no client write API. */
    public Optional<Reputation.Changed> record(Reputation.Action action) {
        var state = registry();
        if (action.tick() != tick() || state.find(action.pair().settlement()).isEmpty()) return Optional.empty();
        boolean aligned = state.diplomacy().beforeAction(action.pair().player());
        if (aligned) repository.markChanged(WorldRepository.Change.DIPLOMACY);
        var change = state.find(action.pair().settlement()).flatMap(v ->
            state.reputation().apply(action, tick(), rules.get(), v.name()));
        change.ifPresent(value -> {
            repository.markChanged(WorldRepository.Change.REPUTATION);
            state.diplomacy().distribute(value, politics.get(), this::active);
            changes.accept(value);
        });
        // A newly hostile trade may itself have been rejected after the adjustment.
        if (aligned) alignmentListener.accept(action.pair().player());
        return change;
    }

    public long tick() {
        checkActive();
        return gameTime.getAsLong();
    }

    public UUID worldId() {
        return registry().worldId();
    }

    public Optional<SettlementId> origin(ChunkKey start, String key) {
        return registry().origin(start, key);
    }

    /** Commit the settlement and its founders before announcing the new identity. */
    public Optional<SettlementView> found(Founding proof, VillageSite bell, List<UUID> villagers,
                                          int beds, boolean present, boolean overlap) {
        var population = populationStore();
        var free = villagers.stream().distinct().filter(id -> Founding.free(population.entity(id))).toList();
        long tick = gameTime.getAsLong();
        if (!proof.observe(tick, free.size(), beds, present, overlap)) return Optional.empty();
        var added = registry().register(bell, tick, SettlementDetails.Origin.ARTIFICIAL);
        added.ifPresent(view -> {
            for (UUID id : free) population.join(id, Optional.empty(), Optional.of(view.id()));
            population.trackFromFounding(view.id());
            announce(view);
        });
        return added;
    }

    private void announce(SettlementView view) {
        repository.markChanged(WorldRepository.Change.SETTLEMENT);
        events.accept(new SettlementRegistered(view.id(), view.details().orElseThrow().origin()));
    }

    /** Empty for an already observed origin. Consumers run synchronously after commit. */
    public Optional<SettlementView> observe(VillageSite site) {
        var kind = site.structure().startsWith("minecraft:") ? SettlementDetails.Origin.NATURAL
            : SettlementDetails.Origin.EXTERNAL;
        var added = registry().register(site, gameTime.getAsLong(), kind);
        added.ifPresent(this::announce);
        return added;
    }

    public boolean validTerritories() { return registry().territories().valid(); }

    /** Operator diagnostics for a registered settlement with a known geographic center. */
    public Territories.Saved territoryState(SettlementId id) {
        return registry().territories().save(id);
    }

    public int updateTerritories(long grace, int interval, boolean expand,
            Function<ChunkKey, Optional<Territories.Evidence>> survey, BooleanSupplier timeLeft) {
        int work = registry().territories().tick(tick(), grace, interval, expand,
            populationStore()::census, survey, timeLeft);
        if (work > 0) repository.markChanged(WorldRepository.Change.TERRITORY);
        return work;
    }

    public int settlementCount() {
        return registry().size();
    }

    public List<SettlementView> settlements(int from, int to) {
        return registry().range(from, to);
    }

    public Optional<DomainError> validate() {
        return RegistryValidation.check(queries.snapshot());
    }

    public boolean toggleDebug() {
        checkActive();
        debug = !debug;
        return debug;
    }

    public boolean debugEnabled() {
        checkActive();
        return debug;
    }

    private void checkActive() {
        checkThread();
        if (repository == null) throw new IllegalStateException("Server stopped");
    }

    private void checkThread() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong server thread");
    }

    @Override
    public void close() {
        checkThread();
        alignmentListener = ignored -> {};
        queries.session = null;
        repository = null;
    }
}
