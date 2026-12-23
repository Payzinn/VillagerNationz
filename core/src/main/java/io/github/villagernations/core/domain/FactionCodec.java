package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;
import java.io.*;
import static io.github.villagernations.core.domain.FactionService.*;
import static io.github.villagernations.core.domain.ContactIndex.ORDER;

/** Schema 11. The outer generation checks lengths and CRC. Never deserialize executable types. */
final class FactionCodec {
    private FactionCodec() {}

    private static void check(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid faction state");
    }

    private static void uuid(DataOutput out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }
    private static void side(DataOutput out, PoliticalSide p) throws IOException {
        out.writeBoolean(p.faction());
        uuid(out, p.id());
    }
    private static void pair(DataOutput out, Pair p) throws IOException {
        side(out, p.a());
        side(out, p.b());
    }
    private static void member(DataOutput out, SettlementId id) throws IOException {
        out.writeBoolean(id != null);
        if (id != null) uuid(out, id.value());
    }
    private static void members(DataOutput out, Set<SettlementId> ids) throws IOException {
        out.writeInt(ids.size());
        for (var id : ids) uuid(out, id.value());
    }
    private static void bid(DataOutput out, Bid b) throws IOException {
        pair(out, b.pair());
        uuid(out, b.sponsor().value());
        out.writeLong(b.age());
        out.writeInt(b.support());
    }

    static byte[] write(FactionService s) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeLong(s.epoch);
            out.writeLong(s.due);
            out.writeBoolean(s.enabled);
            out.writeLong(s.sequence);
            out.writeLong(s.refusals);
            out.writeLong(s.skipped);
            out.writeInt(s.states.size());
            for (var state : s.states.values()) {
                side(out, state.side);
                out.writeUTF(state.name);
                out.writeInt(state.color);
                out.writeLong(state.founded);
                uuid(out, state.capital.value());
                members(out, state.members);
            }
            out.writeInt(s.starts.size());
            for (var e : s.starts.entrySet()) {
                pair(out, e.getKey());
                out.writeLong(e.getValue());
            }
            out.writeInt(s.pause.size());
            for (var e : s.pause.entrySet()) {
                uuid(out, e.getKey().value());
                out.writeLong(e.getValue());
            }
            out.writeInt(s.discontent.size());
            for (var e : s.discontent.entrySet()) {
                uuid(out, e.getKey().value());
                out.writeInt(e.getValue());
            }
            for (var e : s.cooldown.entrySet()) {
                var p = e.getKey();
                if (p.b().faction() && !s.states.containsKey(p.b())) continue;
                out.writeBoolean(true);
                pair(out, p);
                out.writeLong(e.getValue());
            }
            out.writeBoolean(false);
            for (var e : s.office.links.entrySet()) {
                var p = e.getKey();
                if (s.office.cleaning() && (!s.office.valid(p.a()) || !s.office.valid(p.b()))) continue;
                out.writeBoolean(true);
                pair(out, p);
                var edge = e.getValue();
                out.writeInt(edge.score());
                out.writeBoolean(edge.allied());
                out.writeBoolean(edge.converged());
                out.writeInt(edge.refusals());
                out.writeLong(edge.unlock());
            }
            out.writeBoolean(false);
            writeRound(out, s.round);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return bytes.toByteArray();
    }

    private static void writeRound(DataOutput out, Round r) throws IOException {
        out.writeUTF(r.phase.name());
        member(out, r.member);
        member(out, r.contact);
        out.writeBoolean(r.cursor != null);
        if (r.cursor != null) pair(out, r.cursor);
        if (r.phase == Phase.VOTE) bid(out, r.voting);
        out.writeLong(r.sum);
        out.writeInt(r.count);
        out.writeInt(r.leaving.size());
        for (var e : r.leaving.entrySet()) {
            side(out, e.getKey());
            members(out, e.getValue());
        }
        out.writeInt(r.approved.size());
        for (var b : r.approved) bid(out, b);
        out.writeInt(r.changed.size());
        for (var p : r.changed) side(out, p);
        out.writeInt(r.evidence.size());
        for (var e : r.evidence.entrySet()) {
            pair(out, e.getKey());
            out.writeLong(e.getValue().sum);
            out.writeInt(e.getValue().count);
            out.writeInt(e.getValue().distance);
            out.writeBoolean(e.getValue().adjacent);
        }
        out.writeBoolean(r.enemy != null);
        if (r.enemy != null) side(out, r.enemy);
    }

    static void read(FactionService s, byte[] bytes) {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            new Reader(s, input).load();
            check(input.read() == -1);
        } catch (IOException failure) {
            throw new IllegalArgumentException("Truncated faction state", failure);
        }
    }

    private record Reader(FactionService s, DataInputStream in) {
        UUID uuid() throws IOException { return new UUID(in.readLong(), in.readLong()); }

        int count() throws IOException {
            int n = in.readInt();
            check(n >= 0 && n <= in.available());
            return n;
        }

        SettlementId member() throws IOException {
            var id = new SettlementId(uuid());
            check(s.graph.personality(id).isPresent());
            return id;
        }

        PoliticalSide side() throws IOException {
            var p = new PoliticalSide(in.readBoolean(), uuid());
            if (!p.faction()) check(s.graph.personality(new SettlementId(p.id())).isPresent());
            return p;
        }

        Pair pair() throws IOException {
            var a = side();
            var b = side();
            check(a.compareTo(b) < 0);
            return new Pair(a, b);
        }

        Set<SettlementId> members() throws IOException {
            var ids = new TreeSet<>(ORDER);
            for (int i = count(); i > 0; i--) check(ids.add(member()));
            return ids;
        }

        Bid bid() throws IOException {
            var result = new Bid(pair(), member(), in.readLong(), in.readInt());
            check(!result.pair().a().faction() && result.age() >= 0 && result.support() >= 0 && result.support() <= 198);
            return result;
        }

        SettlementId representative(PoliticalSide p) {
            if (!p.faction()) return new SettlementId(p.id());
            check(s.states.containsKey(p));
            return s.states.get(p).capital;
        }

        void load() throws IOException {
            s.epoch = in.readLong();
            s.due = in.readLong();
            s.enabled = in.readBoolean();
            s.sequence = in.readLong();
            s.refusals = in.readLong();
            s.skipped = in.readLong();
            check(s.epoch >= -1 && s.sequence >= 0 && s.refusals >= 0 && s.skipped >= 0
                && (s.enabled ? s.epoch >= 0 && s.due > s.epoch : s.due == Long.MAX_VALUE));
            for (int i = count(); i > 0; i--) {
                var state = new State(side(), in.readUTF(), in.readInt(), in.readLong(), member());
                check(state.side.faction() && !state.name.isBlank() && s.names.add(state.name)
                    && state.founded >= 0 && state.color >= 0 && state.color <= 0xffffff
                    && s.colors.add(state.color) && s.states.putIfAbsent(state.side, state) == null);
                for (var id : members()) s.attach(state, id);
                check(state.members.size() >= 2 && state.members.contains(state.capital));
            }
            var expected = new HashSet<>(s.starts.keySet());
            for (int i = count(); i > 0; i--) {
                var key = pair();
                long tick = in.readLong();
                check(expected.remove(key) && tick >= -1);
                s.starts.put(key, tick);
            }
            check(expected.isEmpty());
            for (int i = count(); i > 0; i--) {
                var id = member();
                long end = in.readLong();
                check(end >= 0 && s.pause.put(id, end) == null);
            }
            for (int i = count(); i > 0; i--) {
                var id = member();
                int n = in.readInt();
                check(s.owners.containsKey(id) && n > 0 && n <= 3 && s.discontent.put(id, n) == null);
            }
            while (in.readBoolean()) {
                var p = pair();
                long end = in.readLong();
                check(!p.a().faction() && end >= 0 && s.dimension(representative(p.a())).equals(s.dimension(representative(p.b())))
                    && !s.cooldown.containsKey(p));
                s.refuse(p, end);
            }
            while (in.readBoolean()) {
                var p = pair();
                check(p.b().faction() && s.office.valid(p.a()) && s.office.valid(p.b())
                    && s.dimension(representative(p.a())).equals(s.dimension(representative(p.b())))
                    && !s.office.links.containsKey(p));
                var link = new Diplomacy.Link(in.readInt(), in.readBoolean(), in.readBoolean(), in.readInt(), in.readLong());
                check(!link.allied() || s.office.capacity(p.a()) && s.office.capacity(p.b()));
                s.office.put(p, link);
            }
            readRound(s.round);
        }

        void readRound(Round r) throws IOException {
            r.phase = Phase.valueOf(in.readUTF());
            check(s.enabled || r.phase == Phase.IDLE);
            r.member = in.readBoolean() ? member() : null;
            r.contact = in.readBoolean() ? member() : null;
            if (in.readBoolean()) r.cursor = pair();
            if (r.phase == Phase.VOTE) r.voting = bid();
            r.sum = in.readLong();
            r.count = in.readInt();
            check(r.count >= 0 && r.count <= s.registry.size() && r.sum >= -100L * r.count && r.sum <= 100L * r.count);
            for (int i = count(); i > 0; i--) check(r.leaving.put(side(), members()) == null);
            for (int i = count(); i > 0; i--) check(r.approved.add(bid()));
            for (int i = count(); i > 0; i--) check(r.changed.add(side()));
            for (int i = count(); i > 0; i--) {
                var key = pair();
                var e = new ForeignOffice.Evidence();
                e.sum = in.readLong();
                e.count = in.readInt();
                e.distance = in.readInt();
                e.adjacent = in.readBoolean();
                check(key.b().faction() && e.count > 0 && e.sum >= -100L * e.count && e.sum <= 100L * e.count
                    && e.distance >= 0 && r.evidence.put(key, e) == null);
            }
            if (in.readBoolean()) r.enemy = side();
        }
    }
}
