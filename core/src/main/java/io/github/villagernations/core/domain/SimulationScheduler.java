package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.SettlementId;
import java.util.Comparator;
import java.util.TreeSet;

/** One persisted appointment per settlement. Equal deadlines always use the same UUID priority. */
final class SimulationScheduler {
    record Task(long due, SettlementId id, int round) {
        Task(long due, SettlementId id) { this(due, id, 0); }
    }

    private final TreeSet<Task> tasks = new TreeSet<>(Comparator.comparingLong(Task::due)
        .thenComparingInt(Task::round).thenComparing(t -> t.id().value()));

    void schedule(Task task) {
        if (!tasks.add(task)) throw new IllegalStateException("Duplicate appointment");
    }

    Task poll(long now) {
        return !tasks.isEmpty() && tasks.first().due() <= now ? tasks.pollFirst() : null;
    }

    boolean contains(Task task) { return tasks.contains(task); }
    long next() { return tasks.isEmpty() ? Long.MAX_VALUE : tasks.first().due(); }
    int size() { return tasks.size(); }
}
