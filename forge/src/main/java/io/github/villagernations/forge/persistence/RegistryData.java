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
import java.nio.file.Files;
import java.nio.file.LinkOption;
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
    public static final int SCHEMA_VERSION = 9;
    private static final String KEY = "villagernations";
    private SettlementRegistry state;
    private Population residents;

    @Override
    public Population population() {
        if (residents == null) {
            residents = new Population(state.worldId(), id -> state.find(id).isPresent(), this::markChanged);
        }
        return residents;
    }

    public static RegistryData open(MinecraftServer server) {
        var storage = server.overworld().getDataStorage();
        var existing = storage.get(RegistryData::decode, KEY);
        if (existing != null) return existing;

        // DimensionDataStorage also returns null after a decode or IO failure.
        // Never let computeIfAbsent replace an unreadable or newer file.
        var file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(KEY + ".dat");
        if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Cannot safely open existing registry");
        }
        var fresh = new RegistryData();
        storage.set(KEY, fresh);
        return fresh;
    }

    public static RegistryData decode(CompoundTag tag) {
        int version = tag.getInt("schemaVersion");
        if (!tag.contains("schemaVersion", Tag.TAG_INT) || version < 1 || version > SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported or missing registry schema");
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
        if (version >= 6) ReputationTags.read(tag, result.state, version);
        if (version < 8 && tag.contains("diplomacy")) throw new IllegalArgumentException("Unexpected diplomacy");
        if (version >= 8) DiplomacyTags.read(tag, result.state.diplomacy(), version, result.population());
        if (version < SCHEMA_VERSION) result.setDirty();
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
    public void markChanged() {
        setDirty();
    }

    @Override
    public Optional<SettlementRegistry> registry() {
        return Optional.ofNullable(state);
    }

    @Override
    public void save(WorldSnapshot next) {
        if (!next.equals(load().orElse(null))) {
            if ((residents != null && !residents.snapshot().isEmpty())
                    || (state != null && (state.reputation().sequence() != 0
                        || state.diplomacy().diagnostics().totals().sequence() != 0))) {
                throw new IllegalStateException("Cannot replace a populated registry");
            }
            state = new SettlementRegistry(next);
            residents = null;
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        var snapshot = load().orElseThrow();
        tag.putInt("schemaVersion", SCHEMA_VERSION);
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
        ReputationTags.write(tag, state.reputation());
        DiplomacyTags.write(tag, snapshot, state.diplomacy());
        return tag;
    }
}
