package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;
import static io.github.villagernations.core.domain.Reputation.Pair;

/** Freeze two append-only index lengths, without copying players on the server tick. A live action settles its player first. */
final class AllianceAlignment {
    private final SettlementId first;
    private final SettlementId second;
    private final long tick;
    private final UUID token;
    private final long sequence;
    private final Set<PlayerId> advanced;
    private final int left, right;
    private int cursor;

    AllianceAlignment(Diplomacy.Pending saved, Reputation ledger) {
        first = saved.first();
        second = saved.second();
        tick = saved.tick();
        token = saved.token();
        sequence = saved.sequence();
        left = saved.left();
        right = saved.right();
        cursor = saved.cursor();
        advanced = new HashSet<>(saved.advanced());
        if (left > ledger.count(first) || right > ledger.count(second)
                || advanced.stream().anyMatch(player -> !pending(ledger, player))) {
            throw new IllegalArgumentException("Invalid player index in alliance");
        }
    }

    Diplomacy.Pending save() {
        return new Diplomacy.Pending(first, second, tick, token, sequence, left, right, cursor, advanced);
    }

    private void adjust(Reputation ledger, PlayerId player) {
        var a = new Pair(player, first);
        var b = new Pair(player, second);
        int delta = (ledger.score(b) - ledger.score(a)) * 10;
        ledger.receive(a, delta, Math.max(tick, ledger.lastTick(a)), token);
        ledger.receive(b, -delta, Math.max(tick, ledger.lastTick(b)), token);
    }

    private boolean pending(Reputation ledger, PlayerId player) {
        int a = ledger.offset(new Pair(player, first));
        if (a < left) return a >= cursor;
        int b = ledger.offset(new Pair(player, second));
        return b < right && b >= cursor - left;
    }

    boolean touches(SettlementId id) { return first.equals(id) || second.equals(id); }

    boolean overlaps(AllianceAlignment earlier) {
        return earlier.touches(first) || earlier.touches(second);
    }

    int remaining() { return left + right - cursor; }

    PlayerId next(Reputation ledger) {
        return cursor < left ? ledger.player(first, cursor) : ledger.player(second, cursor - left);
    }

    void advance(PlayerId player) {
        advanced.remove(player);
        cursor++;
    }

    /**
     * Resolve one player's jobs in treaty order before any new action. An earlier treaty
     * can create a row missing from BOTH frozen prefixes of a later treaty. Carry only
     * rows created in this pass, never rows from a subsequent player action.
     */
    boolean resolve(Reputation ledger, PlayerId player, Set<SettlementId> created) {
        if (pending(ledger, player)) {
            if (!advanced.add(player)) return false;
        } else if (!created.contains(first) && !created.contains(second)) {
            return false;
        }
        var a = new Pair(player, first);
        var b = new Pair(player, second);
        boolean newA = ledger.offset(a) == Integer.MAX_VALUE;
        boolean newB = ledger.offset(b) == Integer.MAX_VALUE;
        adjust(ledger, player);
        if (newA && ledger.offset(a) != Integer.MAX_VALUE) created.add(first);
        if (newB && ledger.offset(b) != Integer.MAX_VALUE) created.add(second);
        return true;
    }
}
