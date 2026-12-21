package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;
import java.util.function.Predicate;

/** A single pass over at most nine cells. Both cell and UUID positions survive a save. */
final class ContactIndex {
    static final Comparator<SettlementId> ORDER = Comparator.comparing(SettlementId::value);
    static final int CELLS = 9;
    private static final int CELL_SIZE = 2 * DiplomacyRules.MAX_RADIUS;
    private static final int PAGE = 16;

    private record Cell(String dimension, int x, int z) {
        static Cell of(SettlementDetails site, int i) {
            return new Cell(site.start().dimensionId(), Math.floorDiv(site.x(), CELL_SIZE) + i % 3 - 1,
                Math.floorDiv(site.z(), CELL_SIZE) + i / 3 - 1);
        }
    }

    private final Map<Cell, NavigableSet<SettlementId>> cells = new HashMap<>();

    void add(SettlementDetails site, SettlementId id) {
        cells.computeIfAbsent(Cell.of(site, 4), ignored -> new TreeSet<>(ORDER)).add(id);
    }

    void remove(SettlementDetails site, SettlementId id) {
        var key = Cell.of(site, 4);
        var cell = cells.get(key);
        cell.remove(id);
        if (cell.isEmpty()) cells.remove(key);
    }

    boolean matches(SettlementDetails site, Diplomacy.Scan from) {
        if (from.after().isEmpty()) return true;
        var cell = cells.get(Cell.of(site, from.cell()));
        return cell != null && cell.contains(from.after().get());
    }

    Diplomacy.Scan advance(SettlementDetails site, Diplomacy.Scan from, Predicate<SettlementId> stop) {
        int cell = from.cell();
        var last = from.after().orElse(null);
        int remaining = PAGE;
        while (cell < CELLS && remaining > 0) {
            var set = cells.get(Cell.of(site, cell));
            // One tree seek per cell and page. Preserve the cost of crossing an empty cell.
            var page = set == null ? Collections.<SettlementId>emptyIterator()
                : last == null ? set.iterator() : set.tailSet(last, false).iterator();
            while (remaining > 0 && page.hasNext()) {
                remaining--;
                last = page.next();
                if (stop.test(last)) return new Diplomacy.Scan(cell, Optional.of(last));
            }
            if (remaining > 0) {
                remaining--;
                last = null;
                cell++;
            }
        }
        return new Diplomacy.Scan(cell, Optional.ofNullable(last));
    }
}
