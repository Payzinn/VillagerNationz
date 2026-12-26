package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.GuardBook;
import io.github.villagernations.core.domain.GuardBook.*;
import java.io.*;
import java.util.*;

/** One bounded, checksummed section. Never serialize physical proof of presence. */
final class GuardCodec {
    private GuardCodec() {}

    private static void write(DataOutput out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID read(DataInput in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    static byte[] encode(Snapshot state) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.writeLong(state.issued());
            out.writeLong(state.sequence());
            out.writeLong(state.lastTick());
            out.writeLong(state.expired());
            if (state.last().isPresent()) {
                var last = state.last().get();
                write(out, last.key().world());
                out.writeLong(last.key().number());
                out.writeUTF(last.reason().name());
                out.writeLong(last.deadline());
            }
            out.writeShort(state.pending().size());
            for (var a : state.pending()) {
                var r = a.request();
                out.writeLong(r.key().number());
                write(out, r.key().world());
                out.writeLong(a.created());
                out.writeLong(r.deadline());
                write(out, r.source().value());
                out.writeByte((a.active() ? 1 : 0) | (r.aid() ? 2 : 0) | (r.target().isPresent() ? 4 : 0));
                if (r.target().isPresent()) write(out, r.target().get().value());
                out.writeByte(r.guards().size());
                for (var id : r.guards()) write(out, id.value());
            }
            out.writeShort(state.pauses().size());
            for (var id : state.pauses().keySet().stream().sorted(Comparator.comparing(PlayerId::value)).toList()) {
                write(out, id.value());
                out.writeLong(state.pauses().get(id));
            }
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static int count(DataInput in) throws IOException {
        int n = in.readUnsignedShort();
        if (n > GuardBook.CAPACITY) throw new IllegalArgumentException("Excessive event count");
        return n;
    }

    static Snapshot decode(byte[] bytes) {
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            long issued = in.readLong(), sequence = in.readLong(), lastTick = in.readLong(), expired = in.readLong();
            var last = issued == 0 ? Optional.<Last>empty() : Optional.of(new Last(
                new Key(read(in), in.readLong()), io.github.villagernations.core.domain.GuardEvents.Result.valueOf(in.readUTF()),
                in.readLong()));
            var rows = new ArrayList<Assignment>();
            for (int i = count(in); i > 0; i--) {
                long serial = in.readLong();
                var key = new Key(read(in), serial);
                long created = in.readLong(), deadline = in.readLong();
                var source = new SettlementId(read(in));
                int flags = in.readUnsignedByte();
                var target = (flags & 4) == 0 ? Optional.<PlayerId>empty() : Optional.of(new PlayerId(read(in)));
                int size = in.readUnsignedByte();
                if (flags > 7 || size < 2 || size > 5) throw new IllegalArgumentException("Invalid event record");
                var guards = new ArrayList<NpcId>(size);
                for (int j = 0; j < size; j++) guards.add(new NpcId(read(in)));
                var request = new Request(key, source, guards, (flags & 2) != 0, target, deadline);
                rows.add(new Assignment(request, created, (flags & 1) != 0));
            }
            var pauses = new HashMap<PlayerId, Long>();
            for (int i = count(in); i > 0; i--) {
                if (pauses.put(new PlayerId(read(in)), in.readLong()) != null)
                    throw new IllegalArgumentException("Duplicate event pause");
            }
            if (in.available() != 0) throw new IllegalArgumentException("Trailing event data");
            return new Snapshot(issued, sequence, lastTick, expired, last, rows, pauses);
        } catch (IOException failure) {
            throw new IllegalArgumentException("Invalid event section", failure);
        }
    }
}
