package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.*;
import io.github.villagernations.core.domain.Diplomacy;
import io.github.villagernations.core.domain.Population;
import java.util.*;
import net.minecraft.nbt.*;

/** One row per center, one packed tuple per canonical edge. No empty pair matrix. */
final class DiplomacyTags {
    private static final int WIDTH = 4;
    private static final String KEY = "diplomacy";

    private static final Set<String> ROW = Set.of("id", "due", "round", "radius", "reviewed", "cell",
        "missionCell", "scan", "mission", "last", "enemy", "edges");

    private DiplomacyTags() {}

    private static void knownKeys(CompoundTag tag, Set<String> keys) {
        if (!keys.containsAll(tag.getAllKeys())) throw new IllegalArgumentException("Unknown diplomatic field");
    }

    static void write(CompoundTag root, WorldSnapshot snapshot, Diplomacy graph) {
        var tag = new CompoundTag();
        var rows = new ListTag();
        var stats = graph.diagnostics().totals();
        tag.putLongArray("totals", new long[]{ stats.sequence(), stats.contacts(), stats.decisions(),
            stats.formed(), stats.refused(), stats.broken() });
        for (var view : snapshot.settlements()) {
            if (view.details().isEmpty()) continue;
            var id = view.id();
            var row = new CompoundTag();
            row.putUUID("id", id.value());
            var schedule = graph.schedule(id);
            row.putLong("due", schedule.due());
            row.putInt("round", schedule.round());
            row.putInt("radius", schedule.radius());
            row.putInt("reviewed", schedule.reviewed());
            row.putInt("cell", schedule.scan().cell());
            row.putInt("missionCell", schedule.mission().cell());
            schedule.scan().after().ifPresent(s -> row.putUUID("scan", s.value()));
            schedule.mission().after().ifPresent(s -> row.putUUID("mission", s.value()));
            schedule.last().ifPresent(s -> row.putUUID("last", s.value()));
            schedule.enemy().ifPresent(s -> row.putUUID("enemy", s.value()));
            // UUID high/low, deadline and a small flags word. Avoid millions of compound fields.
            long[] edges = new long[Math.multiplyExact(WIDTH, graph.linkCount(id))];
            int[] cursor = {0};
            graph.visitLinks(id, (peer, link) -> {
                int i = cursor[0];
                edges[i] = peer.value().getMostSignificantBits();
                edges[i + 1] = peer.value().getLeastSignificantBits();
                edges[i + 2] = link.unlock();
                edges[i + 3] = link.score() + 100 | (link.allied() ? 256 : 0)
                    | (link.converged() ? 512 : 0) | (link.refusals() << 10);
                cursor[0] += WIDTH;
            });
            row.putLongArray("edges", edges);
            rows.add(row);
        }
        tag.put("schedules", rows);
        var progress = graph.progress();
        tag.putLong("skipped", progress.skipped());
        tag.putBoolean("alignmentTurn", progress.alignmentTurn());
        var retired = new ListTag();
        progress.retired().stream().map(SettlementId::value).sorted().forEach(id -> retired.add(NbtUtils.createUUID(id)));
        tag.put("retired", retired);
        var jobs = new ListTag();
        for (var job : progress.jobs()) {
            var pending = new CompoundTag();
            pending.putUUID("first", job.first().value());
            pending.putUUID("second", job.second().value());
            pending.putLong("tick", job.tick());
            pending.putUUID("token", job.token());
            pending.putInt("left", job.left());
            pending.putInt("right", job.right());
            pending.putInt("cursor", job.cursor());
            var advanced = new ListTag();
            job.advanced().stream().map(PlayerId::value).sorted().forEach(p -> advanced.add(NbtUtils.createUUID(p)));
            pending.put("advanced", advanced);
            pending.putLong("sequence", job.sequence());
            jobs.add(pending);
        }
        tag.put("alignments", jobs);
        root.put(KEY, tag);
    }

    private static void require(CompoundTag row, String name, int type) {
        if (!row.contains(name, type)) throw new IllegalArgumentException("Invalid diplomatic field " + name);
    }

    private static UUID uuid(CompoundTag row, String name) {
        if (!row.hasUUID(name)) throw new IllegalArgumentException("Invalid diplomatic UUID");
        return row.getUUID(name);
    }

    private static Optional<SettlementId> cursor(CompoundTag row, String name) {
        return row.contains(name) ? Optional.of(new SettlementId(uuid(row, name))) : Optional.empty();
    }

    private static Diplomacy.Pending pending(CompoundTag job, long legacySequence) {
        var keys = new HashSet<>(Set.of("first", "second", "tick", "token", "left", "right", "cursor", "advanced"));
        long sequence = legacySequence;
        if (legacySequence < 0) {
            keys.add("sequence");
            require(job, "sequence", Tag.TAG_LONG);
            sequence = job.getLong("sequence");
        }
        knownKeys(job, keys);
        require(job, "tick", Tag.TAG_LONG);
        for (var key : List.of("left", "right", "cursor")) require(job, key, Tag.TAG_INT);
        if (!(job.get("advanced") instanceof ListTag list)) throw new IllegalArgumentException("Missing players");
        var players = new HashSet<PlayerId>();
        for (var entry : list) {
            if (!players.add(new PlayerId(NbtUtils.loadUUID(entry)))) throw new IllegalArgumentException("Duplicate player");
        }
        return new Diplomacy.Pending(new SettlementId(uuid(job, "first")),
            new SettlementId(uuid(job, "second")), job.getLong("tick"), uuid(job, "token"), sequence,
            job.getInt("left"), job.getInt("right"), job.getInt("cursor"), players);
    }

    private static Diplomacy.Progress progress(CompoundTag tag, int version, long sequence,
                                                Diplomacy graph, Population population) {
        var jobs = new ArrayList<Diplomacy.Pending>();
        if (version == 8) {
            if (tag.contains("alignment")) {
                require(tag, "alignment", Tag.TAG_COMPOUND);
                var job = pending(tag.getCompound("alignment"), sequence);
                if (!graph.allies(job.first(), id -> true).contains(job.second())) {
                    throw new IllegalArgumentException("Invalid legacy treaty");
                }
                jobs.add(job);
            }
            return new Diplomacy.Progress(jobs, !jobs.isEmpty(), 0, Set.of());
        }
        require(tag, "skipped", Tag.TAG_LONG);
        require(tag, "alignmentTurn", Tag.TAG_BYTE);
        if ((tag.getByte("alignmentTurn") & ~1) != 0 || !(tag.get("alignments") instanceof ListTag work)
                || work.size() > Diplomacy.MAX_ALIGNMENTS || !(tag.get("retired") instanceof ListTag retired)) {
            throw new IllegalArgumentException("Malformed work queues");
        }
        for (var item : work) {
            if (!(item instanceof CompoundTag job)) throw new IllegalArgumentException("Invalid job");
            jobs.add(pending(job, -1));
        }
        var ids = new HashSet<SettlementId>();
        for (var item : retired) {
            var id = new SettlementId(NbtUtils.loadUUID(item));
            if (!ids.add(id) || !population.census(id).trackedFromFounding()) {
                throw new IllegalArgumentException("Invalid retired center");
            }
            population.forgetExpiry(id);
        }
        return new Diplomacy.Progress(jobs, tag.getBoolean("alignmentTurn"), tag.getLong("skipped"), ids);
    }

    static void read(CompoundTag root, Diplomacy graph, int version, Population population) {
        require(root, KEY, Tag.TAG_COMPOUND);
        var tag = root.getCompound(KEY);
        knownKeys(tag, version == 8 ? Set.of("totals", "schedules", "alignment")
            : Set.of("totals", "schedules", "alignments", "skipped", "alignmentTurn", "retired"));
        require(tag, "totals", Tag.TAG_LONG_ARRAY);
        var totals = tag.getLongArray("totals");
        if (totals.length != 6 || !(tag.get("schedules") instanceof ListTag rows)
                || !rows.isEmpty() && rows.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Malformed diplomacy data");
        }
        var schedules = new HashMap<SettlementId, Diplomacy.Schedule>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            knownKeys(row, ROW);
            var id = new SettlementId(uuid(row, "id"));
            require(row, "due", Tag.TAG_LONG);
            for (var key : List.of("round", "radius", "reviewed", "cell", "missionCell")) require(row, key, Tag.TAG_INT);
            var schedule = new Diplomacy.Schedule(row.getLong("due"), row.getInt("round"), row.getInt("radius"),
                new Diplomacy.Scan(row.getInt("cell"), cursor(row, "scan")),
                new Diplomacy.Scan(row.getInt("missionCell"), cursor(row, "mission")),
                cursor(row, "last"), row.getInt("reviewed"), cursor(row, "enemy"));
            if (schedules.put(id, schedule) != null) throw new IllegalArgumentException("Duplicate appointment");
            require(row, "edges", Tag.TAG_LONG_ARRAY);
            long[] edges = row.getLongArray("edges");
            if (edges.length % WIDTH != 0) throw new IllegalArgumentException("Truncated diplomacy row");
            for (int j = 0; j < edges.length; j += WIDTH) {
                var other = new SettlementId(new UUID(edges[j], edges[j + 1]));
                long flags = edges[j + 3];
                if ((flags & ~0x3fffL) != 0) throw new IllegalArgumentException("Unknown diplomatic flags");
                int word = (int) flags;
                graph.restoreLink(id, other, new Diplomacy.Link((word & 255) - 100, (word & 256) != 0,
                    (word & 512) != 0, word >> 10, edges[j + 2]));
            }
        }
        graph.restore(schedules, new Diplomacy.Totals(totals[0], totals[1], totals[2],
            totals[3], totals[4], totals[5]), progress(tag, version, totals[0], graph, population));
    }
}
