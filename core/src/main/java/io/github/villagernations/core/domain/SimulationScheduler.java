package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.SettlementId;
import java.util.Comparator;
import java.util.TreeSet;

/** One persisted appointment per settlement. Equal deadlines always use the same UUID priority. */
final class SimulationScheduler {
    record Task(long due, SettlementId id) {}

    private final TreeSet<Task> tasks = new TreeSet<>(Comparator.comparingLong(Task::due)
        .thenComparing(t -> t.id().value()));

    void schedule(Task task) {
        if (!tasks.add(task)) throw new IllegalStateException("Duplicate appointment");
    }

    Task poll(long now) {
        return !tasks.isEmpty() && tasks.first().due() <= now ? tasks.pollFirst() : null;
    }

    boolean contains(Task task) { return tasks.contains(task); }
    int size() { return tasks.size(); }
}
