package io.github.villagernations.forge.persistence;

import io.github.villagernations.core.port.WorldRepository.Change;
import java.io.*;
import java.util.Set;
import java.util.zip.CRC32C;
import net.minecraft.nbt.*;

/** Private per-world buffers. Only a detached copy may escape to a caller of save(CompoundTag). */
final class RegistrySections {
    private static final Set<String> KEYS = Set.of("schemaVersion", "generation", "sites", "people", "politics",
        "ledger", "checksum");
    private static final Set<String> EVENT_KEYS = Set.of("schemaVersion", "generation", "sites", "people",
        "politics", "ledger", "events", "checksum");
    private byte[] events;
    private byte[] sites;
    private byte[] people;
    private byte[] politics;
    private byte[] ledger;
    private long sequence = -1;

    void invalidate(Change change) {
        switch (change) {
            case SETTLEMENT -> { sites = null; politics = null; }
            case POPULATION -> { sites = null; people = null; } // Coverage and emptySince live on the site.
            case TERRITORY -> sites = null;
            case DIPLOMACY -> politics = null;
            case REPUTATION -> ledger = null;
            case GUARD_EVENTS -> events = null;
        }
    }

    private static byte[] encode(CompoundTag tag) {
        try {
            var bytes = new ByteArrayOutputStream();
            NbtIo.write(tag, new DataOutputStream(bytes));
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot encode registry section", failure);
        }
    }

    private static CompoundTag read(byte[] bytes) {
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var tag = NbtIo.read(in);
            if (in.available() != 0) throw new IllegalArgumentException("Trailing section data");
            return tag;
        } catch (IOException failure) {
            throw new IllegalArgumentException("Cannot decode registry section", failure);
        }
    }

    private static void number(CRC32C crc, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) crc.update((int) (value >>> shift));
    }

    private long checksum(int version, long generation) {
        var crc = new CRC32C();
        number(crc, version);
        number(crc, generation);
        for (byte[] bytes : new byte[][]{sites, people, politics, ledger}) {
            number(crc, bytes.length);
            crc.update(bytes, 0, bytes.length);
        }
        if (version >= 12) {
            number(crc, events.length);
            crc.update(events);
        }
        return crc.getValue();
    }

    CompoundTag pack(RegistryData data, long generation) {
        var registry = data.registry().orElseThrow();
        if (sites == null) sites = encode(data.sites());
        if (people == null) people = encode(data.people());
        if (politics == null) {
            var graph = new CompoundTag();
            DiplomacyTags.write(graph, registry.snapshot(), registry.diplomacy());
            graph.putByteArray("factions", registry.diplomacy().factions().save());
            politics = encode(graph);
        }
        // A diplomacy page can also change many scores, or advance cursors without touching any.
        if (ledger == null || sequence != registry.reputation().sequence()) {
            ledger = ReputationCodec.encode(registry.reputation());
            sequence = registry.reputation().sequence();
        }
        if (events == null) events = GuardCodec.encode(registry.guardBook().snapshot());
        var result = new CompoundTag();
        result.putInt("schemaVersion", RegistryData.SCHEMA_VERSION);
        result.putLong("generation", generation);
        result.putByteArray("sites", sites);
        result.putByteArray("people", people);
        result.putByteArray("politics", politics);
        result.putByteArray("ledger", ledger);
        result.putByteArray("events", events);
        result.putLong("checksum", checksum(RegistryData.SCHEMA_VERSION, generation));
        return result;
    }

    static CompoundTag unpack(CompoundTag root) {
        boolean current = root.getInt("schemaVersion") >= 12;
        if (!(current ? EVENT_KEYS : KEYS).equals(root.getAllKeys()) || !root.contains("generation", Tag.TAG_LONG)
                || root.getLong("generation") < 0 || !root.contains("checksum", Tag.TAG_LONG)) {
            throw new IllegalArgumentException("Invalid registry manifest");
        }
        var parts = new RegistrySections();
        parts.sites = root.getByteArray("sites");
        parts.people = root.getByteArray("people");
        parts.politics = root.getByteArray("politics");
        parts.ledger = root.getByteArray("ledger");
        if (current) parts.events = root.getByteArray("events");
        if (parts.checksum(root.getInt("schemaVersion"), root.getLong("generation")) != root.getLong("checksum")) {
            throw new IllegalArgumentException("Damaged or inconsistent registry generation");
        }
        var result = read(parts.sites);
        var census = read(parts.people);
        var graph = read(parts.politics);
        if (!result.getAllKeys().equals(Set.of("worldId", "createdAtTick", "settlements"))
                || !census.getAllKeys().equals(Set.of("population"))
                || !graph.getAllKeys().equals(root.getInt("schemaVersion") == 10
                    ? Set.of("diplomacy") : Set.of("diplomacy", "factions"))) {
            throw new IllegalArgumentException("Unexpected registry section");
        }
        if (graph.contains("factions")) result.put("factions", graph.get("factions"));
        result.put("population", census.get("population"));
        result.put("diplomacy", graph.get("diplomacy"));
        result.putByteArray("ledger", parts.ledger);
        if (current) result.putByteArray("events", parts.events);
        return result;
    }
}
