package io.github.villagernations.core.application;

import io.github.villagernations.api.VillagerNationsApi;
import io.github.villagernations.api.model.WorldSnapshot;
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
    private final VillagerNationsApi queries = this::snapshot;
    private WorldRepository repository;
    private boolean debug;

    public WorldRuntime(WorldRepository repository, LongSupplier gameTime, Supplier<UUID> ids) {
        this.repository = Objects.requireNonNull(repository);
        Objects.requireNonNull(gameTime);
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

    private WorldSnapshot snapshot() {
        checkActive();
        return repository.load().orElseThrow(() -> new IllegalStateException("Registry missing"));
    }

    public Optional<DomainError> validate() {
        return RegistryValidation.check(snapshot());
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
