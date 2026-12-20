package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;
import java.util.function.Consumer;
import static io.github.villagernations.core.domain.Reputation.Pair;

/** Freeze two append-only index lengths, without copying players on the server tick. A live action settles its player first. */
final class AllianceAlignment {
    private final SettlementId first;
    private final SettlementId second;
    private final long tick;
    private final UUID token;
    private final Set<PlayerId> advanced;
    private final int left, right;
    private int cursor;

    AllianceAlignment(Diplomacy.Pending saved, Reputation ledger) {
        first = saved.first();
        second = saved.second();
        tick = saved.tick();
        token = saved.token();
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
        return new Diplomacy.Pending(first, second, tick, token, left, right, cursor, advanced);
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

    boolean beforeAction(Reputation ledger, PlayerId player) {
        if (!pending(ledger, player) || !advanced.add(player)) return false;
        adjust(ledger, player);
        return true;
    }

    boolean step(Reputation ledger, Consumer<PlayerId> aligned) {
        if (cursor == left + right) return true;
        var player = cursor < left ? ledger.player(first, cursor) : ledger.player(second, cursor - left);
        if (pending(ledger, player) && !advanced.remove(player)) {
            adjust(ledger, player);
            aligned.accept(player);
        }
        return ++cursor == left + right;
    }
}
