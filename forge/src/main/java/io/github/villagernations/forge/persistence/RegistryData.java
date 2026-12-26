package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.api.model.NpcView;
import io.github.villagernations.api.model.NpcId;
import io.github.villagernations.api.model.SettlementDetails;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.port.WorldRepository;
import io.github.villagernations.core.domain.SettlementRegistry;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import java.util.ArrayList;
import io.github.villagernations.core.domain.Population;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

/** Canonical overworld registry shared by all dimensions of one server. */
public final class RegistryData extends SavedData implements WorldRepository {
    public static final int SCHEMA_VERSION = 12;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(RegistryData.class);
    private static final String KEY = "villagernations";
    private SettlementRegistry state;
    private Population residents;
    private final RegistryFile file;

    public RegistryData() { this(new RegistryFile()); }

    RegistryData(RegistryFile file) { this.file = file; }

    private RegistrySections sections = new RegistrySections();
    private long generation;
    private long changes;
    private boolean opened;
    private boolean writing;

    @Override
    public Population population() {
        if (residents == null) {
            residents = new Population(state.worldId(), id -> state.find(id).isPresent(), () -> markChanged(Change.POPULATION));
        }
        return residents;
    }

    public static RegistryData open(MinecraftServer server) {
        var storage = server.overworld().getDataStorage();
        var existing = storage.get(RegistryData::decode, KEY);


        // DimensionDataStorage also returns null after a decode or IO failure.
        // Never let computeIfAbsent replace an unreadable or newer file.
        var file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(KEY + ".dat");
        if (existing != null) {
            if (!existing.opened) {
                try {
                    existing.file.loaded(file);
                    existing.opened = true;
                } catch (IOException failure) {
                    throw new IllegalStateException("Cannot verify loaded registry", failure);
                }
            }
            return existing;
        }
        if (!RegistryFile.absent(file)) {
            throw new IllegalStateException("Cannot safely open existing registry");
        }
        var fresh = new RegistryData();
        fresh.opened = true;
        storage.set(KEY, fresh);
        return fresh;
    }

    public static RegistryData decode(CompoundTag tag) {
        int version = tag.getInt("schemaVersion");
        if (!tag.contains("schemaVersion", Tag.TAG_INT) || version < 1 || version > SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported or missing registry schema");
        }
        long generation = 0;
        if (version >= 10) {
            generation = tag.getLong("generation");
            tag = RegistrySections.unpack(tag);
        } else if (tag.contains("generation") || tag.contains("ledger") || tag.contains("checksum")) {
            throw new IllegalArgumentException("Invalid legacy manifest");
        }
        if (!tag.hasUUID("worldId") || !tag.contains("createdAtTick", Tag.TAG_LONG)
                || !(tag.get("settlements") instanceof ListTag entries)
                || (!entries.isEmpty() && entries.getElementType() != Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid registry header");
        }
        var land = new java.util.HashMap<SettlementId, io.github.villagernations.core.domain.Territories.Saved>();
        var views = new ArrayList<SettlementView>();
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getCompound(i);
            if (!entry.hasUUID("id") || !entry.contains("name", Tag.TAG_STRING)) {
                throw new IllegalArgumentException("Invalid settlement record");
            }
            var id = new SettlementId(entry.getUUID("id"));
            String name = entry.getString("name");
            if (version == 1 || (entry.contains("legacy", Tag.TAG_BYTE) && entry.getBoolean("legacy"))) {
                if (entry.contains("details") || entry.contains("territory")) throw new IllegalArgumentException("Unexpected legacy details");
                views.add(new SettlementView(id, name));
            } else {
                var details = details(entry.getCompound("details"), version);
                views.add(new SettlementView(id, name, Optional.of(details)));
                if (version >= 5) land.put(id, TerritoryTags.decode(entry.getCompound("territory"), details.centerChunk()));
            }
        }
        var result = new RegistryData();
        result.state = new SettlementRegistry(new WorldSnapshot(tag.getUUID("worldId"), tag.getLong("createdAtTick"), views), land);
        if (version < 3) {
            if (tag.contains("population")) throw new IllegalArgumentException("Unexpected population");
        } else {
            if (!(tag.get("population") instanceof ListTag people)
                    || (!people.isEmpty() && people.getElementType() != Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Missing population");
            }
            var population = result.population();
            for (int i = 0; i < people.size(); i++) {
                var person = people.getCompound(i);
                if (!person.hasUUID("npc") || !person.hasUUID("entity")
                        || (person.contains("owner") && !person.hasUUID("owner"))) {
                    throw new IllegalArgumentException("Malformed NPC identity");
                }
                var form = NpcView.Form.valueOf(person.getString("form"));
                if (version < 7 && (form == NpcView.Form.GUARD || form == NpcView.Form.IRON_GOLEM)) {
                    throw new IllegalArgumentException("Defender in legacy census");
                }
                population.restore(new NpcView(new NpcId(person.getUUID("npc")), person.getUUID("entity"),
                    person.hasUUID("owner") ? Optional.of(new SettlementId(person.getUUID("owner"))) : Optional.empty(),
                    form, NpcView.Presence.valueOf(person.getString("presence"))));
            }
            for (int i = 0; i < entries.size(); i++) {
                var entry = entries.getCompound(i);
                if (version >= 4 && entry.contains("trackedFromFounding")) {
                    if (!entry.contains("trackedFromFounding", Tag.TAG_BYTE)
                            || entry.getByte("trackedFromFounding") != 1
                            || views.get(i).details().map(SettlementDetails::origin).orElse(null)
                                != SettlementDetails.Origin.ARTIFICIAL) {
                        throw new IllegalArgumentException("Invalid census coverage");
                    }
                    population.trackFromFounding(views.get(i).id());
                }
                // A v3 timestamp describes only the last known death. It cannot release a site.
                if (!entry.contains("emptySince")) continue;
                if (!entry.contains("emptySince", Tag.TAG_LONG)) throw new IllegalArgumentException("Invalid time");
                population.restoreEmpty(views.get(i).id(), entry.getLong("emptySince"));
            }
        }
        if (version >= 10) ReputationCodec.decode(tag.getByteArray("ledger"), result.state);
        else if (version >= 6) ReputationTags.read(tag, result.state, version);
        if (version < 8 && tag.contains("diplomacy")) throw new IllegalArgumentException("Unexpected diplomacy");
        if (version >= 8) DiplomacyTags.read(tag, result.state.diplomacy(), version, result.population());
        if (version >= 11) result.state.diplomacy().factions().restore(tag.getByteArray("factions"));
        if (version >= 12) {
            result.state.guardBook().restore(GuardCodec.decode(tag.getByteArray("events")), result.state, result.population());
        } else if (tag.contains("events")) throw new IllegalArgumentException("Events in old schema");
        result.generation = generation;
        result.setDirty(version < SCHEMA_VERSION);
        return result;
    }

    private static SettlementDetails details(CompoundTag tag, int version) {
        for (String field : new String[]{"startX", "startZ", "x", "y", "z", "rgb"}) {
            if (!tag.contains(field, Tag.TAG_INT)) throw new IllegalArgumentException("Invalid " + field);
        }
        if (!tag.contains("founded", Tag.TAG_LONG) || !tag.contains("seed", Tag.TAG_LONG)) {
            throw new IllegalArgumentException("Missing settlement time or seed");
        }
        var start = new ChunkKey(tag.getString("dimension"), tag.getInt("startX"), tag.getInt("startZ"));
        return new SettlementDetails(start, tag.getString("structure"), tag.getInt("x"), tag.getInt("y"),
            tag.getInt("z"), tag.getInt("rgb"), tag.getLong("founded"), tag.getLong("seed"),
            version == 2 ? SettlementDetails.Origin.NATURAL : SettlementDetails.Origin.valueOf(tag.getString("origin")));
    }

    private static CompoundTag encode(SettlementDetails d) {
        var tag = new CompoundTag();
        tag.putString("origin", d.origin().name());
        tag.putString("dimension", d.start().dimensionId());
        tag.putString("structure", d.structure());
        tag.putInt("startX", d.start().chunkX());
        tag.putInt("startZ", d.start().chunkZ());
        tag.putInt("x", d.x());
        tag.putInt("y", d.y());
        tag.putInt("z", d.z());
        tag.putInt("rgb", d.rgb());
        tag.putLong("founded", d.foundedAtTick());
        tag.putLong("seed", d.personalitySeed());
        return tag;
    }

    @Override
    public void setDirty(boolean dirty) {
        if (dirty) markChanged();
        else super.setDirty(false);
    }

    @Override
    public void markChanged() {
        sections = new RegistrySections();
        changes++;
        super.setDirty(true);
    }

    @Override
    public void markChanged(Change change) {
        sections.invalidate(change);
        changes++;
        super.setDirty(true);
    }

    @Override
    public Optional<SettlementRegistry> registry() {
        return Optional.ofNullable(state);
    }

    @Override
    public void save(WorldSnapshot next) {
        if (!next.equals(load().orElse(null))) {
            if ((residents != null && !residents.snapshot().isEmpty())
                    || (state != null && (state.guardBook().snapshot().issued() != 0 || state.reputation().sequence() != 0
                        || state.diplomacy().diagnostics().totals().sequence() != 0))) {
                throw new IllegalStateException("Cannot replace a populated registry");
            }
            state = new SettlementRegistry(next);
            residents = null;
            markChanged();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        // A caller can mutate its tag freely. Never lend it the file writer's cache.
        return tag.merge(new RegistrySections().pack(this, generation));
    }

    @Override
    public void save(File target) {
        if (!isDirty()) return;
        if (writing) throw new IllegalStateException("Concurrent registry save");
        writing = true;
        long captured = changes;
        long start = System.nanoTime();
        try {
            long next = Math.incrementExact(generation);
            var root = new CompoundTag();
            root.put("data", sections.pack(this, next));
            NbtUtils.addCurrentDataVersion(root);
            if (captured != changes) {
                sections = new RegistrySections();
                throw new IllegalStateException("Registry changed during capture");
            }
            long prepared = System.nanoTime();
            file.publish(target.toPath(), out -> NbtIo.write(root, out));
            generation = next;
            if (captured == changes) setDirty(false);
            LOG.debug("Registry generation {} prepared in {} us, published in {} us", next,
                (prepared - start) / 1000, (System.nanoTime() - prepared) / 1000);
        } catch (IOException failure) {
            throw new UncheckedIOException("Registry save failed, check disk and previous generation", failure);
        } finally {
            writing = false;
        }
    }

    CompoundTag sites() {
        var tag = new CompoundTag();
        var snapshot = load().orElseThrow();
        tag.putUUID("worldId", snapshot.worldId());
        tag.putLong("createdAtTick", snapshot.createdAtTick());
        var entries = new ListTag();
        for (var view : snapshot.settlements()) {
            var entry = new CompoundTag();
            entry.putUUID("id", view.id().value());
            entry.putString("name", view.name());
            view.details().ifPresentOrElse(d -> {
                entry.put("details", encode(d));
                entry.put("territory", TerritoryTags.encode(state.territories().save(view.id()), d.centerChunk()));
            },
                () -> entry.putBoolean("legacy", true));
            var census = population().census(view.id());
            if (census.trackedFromFounding()) entry.putBoolean("trackedFromFounding", true);
            census.emptySince().ifPresent(tick -> entry.putLong("emptySince", tick));
            entries.add(entry);
        }
        tag.put("settlements", entries);
        return tag;
    }

    CompoundTag people() {
        var tag = new CompoundTag();
        var people = new ListTag();
        for (var row : population().snapshot()) {
            var person = new CompoundTag();
            person.putUUID("npc", row.id().value());
            person.putUUID("entity", row.entityId());
            row.settlement().ifPresent(id -> person.putUUID("owner", id.value()));
            person.putString("form", row.form().name());
            person.putString("presence", Population.persistent(row.presence()).name());
            people.add(person);
        }
        tag.put("population", people);
        return tag;
    }
}
