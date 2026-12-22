package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.PlayerId;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.core.domain.Reputation;
import io.github.villagernations.core.domain.SettlementRegistry;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.function.Function;

/** Ordered big-endian rows. The dictionaries are local to this payload, never graph ordinals. */
final class ReputationCodec {
    private static final int UUID_BYTES = 16;
    private static final int HEADER = Long.BYTES + 3 * Integer.BYTES;
    private static final int ROW = 2 * Integer.BYTES + Long.BYTES + 4 + Integer.BYTES;
    private static final int CURED = 1 << 30;
    private static final int DEFENDED = 1 << 31;
    private static final int COUNT = ~(CURED | DEFENDED);

    private ReputationCodec() {}

    static byte[] encode(Reputation ledger) {
        var players = new LinkedHashMap<PlayerId, Integer>();
        var villages = new LinkedHashMap<SettlementId, Integer>();
        long[] events = {0};
        ledger.visit((key, row) -> {
            players.computeIfAbsent(key.player(), p -> players.size());
            villages.computeIfAbsent(key.settlement(), v -> villages.size());
            events[0] += row.events().size();
        });
        int size = Math.toIntExact(HEADER + (long) ROW * ledger.size()
            + UUID_BYTES * (events[0] + players.size() + villages.size()));
        var out = ByteBuffer.allocate(size);
        out.putLong(ledger.sequence()).putInt(ledger.size());
        out.putInt(players.size());
        players.keySet().forEach(p -> write(out, p.value()));
        out.putInt(villages.size());
        villages.keySet().forEach(v -> write(out, v.value()));
        ledger.visit((key, row) -> {
            out.putInt(players.get(key.player())).putInt(villages.get(key.settlement()));
            out.putLong(row.tick()).put((byte) row.score()).put((byte) row.remainder());
            out.put((byte) row.trades()).put((byte) row.gifts());
            out.putInt(row.events().size() | (row.cured() ? CURED : 0) | (row.defended() ? DEFENDED : 0));
            if (row.events().size() == 1) write(out, row.events().iterator().next());
            else row.events().stream().sorted().forEach(id -> write(out, id));
        });
        if (out.hasRemaining()) throw new IllegalStateException("Reputation length changed during encoding");
        return out.array();
    }

    private static void write(ByteBuffer out, UUID id) {
        out.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID uuid(ByteBuffer in) {
        return new UUID(in.getLong(), in.getLong());
    }

    private static <T> List<T> dictionary(ByteBuffer in, int rows, Function<UUID, T> convert) {
        int count = in.getInt();
        if (count < 0 || count > rows || count > in.remaining() / UUID_BYTES) {
            throw new IllegalArgumentException("Invalid reputation dictionary");
        }
        var values = new ArrayList<T>(count);
        var unique = new HashSet<T>();
        for (int i = 0; i < count; i++) {
            T id = convert.apply(uuid(in));
            if (!unique.add(id)) throw new IllegalArgumentException("Duplicate reputation identity");
            values.add(id);
        }
        return values;
    }

    static void decode(byte[] bytes, SettlementRegistry state) {
        try {
            var in = ByteBuffer.wrap(bytes);
            long sequence = in.getLong();
            int rows = in.getInt();
            if (rows < 0 || rows > in.remaining() / (ROW + UUID_BYTES)) {
                throw new IllegalArgumentException("Invalid reputation count");
            }
            var players = dictionary(in, rows, PlayerId::new);
            var villages = dictionary(in, rows, SettlementId::new);
            for (var id : villages) {
                if (state.find(id).isEmpty()) throw new IllegalArgumentException("Unknown settlement in ledger");
            }
            var saved = new LinkedHashMap<Reputation.Pair, Reputation.Entry>();
            for (int i = 0; i < rows; i++) {
                var pair = new Reputation.Pair(players.get(in.getInt()), villages.get(in.getInt()));
                long tick = in.getLong();
                int score = in.get(), remainder = in.get(), trades = in.get(), gifts = in.get();
                int flags = in.getInt();
                int count = flags & COUNT;
                if (count == 0 || count > in.remaining() / UUID_BYTES) {
                    throw new IllegalArgumentException("Invalid event count");
                }
                Set<UUID> events = count == 1 ? Set.of(uuid(in)) : new HashSet<>();
                if (count > 1) {
                    for (int j = 0; j < count; j++) {
                        if (!events.add(uuid(in))) throw new IllegalArgumentException("Duplicate event");
                    }
                }
                var entry = new Reputation.Entry(score, tick, trades, gifts, (flags & CURED) != 0,
                    (flags & DEFENDED) != 0, events, remainder);
                if (saved.put(pair, entry) != null) throw new IllegalArgumentException("Duplicate reputation");
            }
            if (in.hasRemaining()) throw new IllegalArgumentException("Trailing reputation data");
            state.reputation().restore(sequence, saved);
        } catch (BufferUnderflowException | IndexOutOfBoundsException invalid) {
            throw new IllegalArgumentException("Truncated or invalid reputation data", invalid);
        }
    }
}
