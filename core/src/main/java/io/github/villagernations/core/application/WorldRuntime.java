package io.github.villagernations.core.application;

import io.github.villagernations.api.VillagerNationsApi;
import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.SettlementRegistered;
import io.github.villagernations.core.domain.SettlementRegistry;
import io.github.villagernations.core.domain.VillageSite;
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
    private final VillagerNationsApi queries = new VillagerNationsApi() {
        public WorldSnapshot snapshot() { return registry().snapshot(); }
        public Optional<SettlementView> settlement(SettlementId id) { return registry().find(id); }
        public List<SettlementView> centeredIn(ChunkKey chunk) { return registry().centeredIn(chunk); }
    };
    private final LongSupplier gameTime;
    private final Consumer<SettlementRegistered> events;
    private WorldRepository repository;
    private boolean debug;

    public WorldRuntime(WorldRepository repository, LongSupplier gameTime, Supplier<UUID> ids) {
        this(repository, gameTime, ids, event -> {});
    }

    public WorldRuntime(WorldRepository repository, LongSupplier gameTime, Supplier<UUID> ids,
                        Consumer<SettlementRegistered> events) {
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

    /** Empty for an already observed origin. Consumers run synchronously after commit. */
    public Optional<SettlementView> observe(VillageSite site) {
        var added = registry().register(site, gameTime.getAsLong());
        added.ifPresent(view -> {
            repository.markChanged();
            events.accept(new SettlementRegistered(view.id()));
        });
        return added;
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
        repository = null;
    }
}
