package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.api.model.SettlementDetails;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.port.WorldRepository;
import io.github.villagernations.core.domain.SettlementRegistry;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

/** Canonical overworld registry shared by all dimensions of one server. */
public final class RegistryData extends SavedData implements WorldRepository {
    public static final int SCHEMA_VERSION = 2;
    private static final String KEY = "villagernations";
    private SettlementRegistry state;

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
        if (!tag.contains("schemaVersion", Tag.TAG_INT) || (version != 1 && version != SCHEMA_VERSION)) {
            throw new IllegalArgumentException("Unsupported or missing registry schema");
        }
        if (!tag.hasUUID("worldId") || !tag.contains("createdAtTick", Tag.TAG_LONG)
                || !(tag.get("settlements") instanceof ListTag entries)
                || (!entries.isEmpty() && entries.getElementType() != Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid registry header");
        }
        var views = new ArrayList<SettlementView>();
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getCompound(i);
            if (!entry.hasUUID("id") || !entry.contains("name", Tag.TAG_STRING)) {
                throw new IllegalArgumentException("Invalid settlement record");
            }
            var id = new SettlementId(entry.getUUID("id"));
            String name = entry.getString("name");
            if (version == 1 || (entry.contains("legacy", Tag.TAG_BYTE) && entry.getBoolean("legacy"))) {
                if (entry.contains("details")) throw new IllegalArgumentException("Unexpected legacy details");
                views.add(new SettlementView(id, name));
            } else {
                views.add(new SettlementView(id, name, Optional.of(details(entry.getCompound("details")))));
            }
        }
        var result = new RegistryData();
        result.state = new SettlementRegistry(new WorldSnapshot(tag.getUUID("worldId"), tag.getLong("createdAtTick"), views));
        if (version == 1) result.setDirty();
        return result;
    }

    private static SettlementDetails details(CompoundTag tag) {
        for (String field : new String[]{"startX", "startZ", "x", "y", "z", "rgb"}) {
            if (!tag.contains(field, Tag.TAG_INT)) throw new IllegalArgumentException("Invalid " + field);
        }
        if (!tag.contains("founded", Tag.TAG_LONG) || !tag.contains("seed", Tag.TAG_LONG)) {
            throw new IllegalArgumentException("Missing settlement time or seed");
        }
        var start = new ChunkKey(tag.getString("dimension"), tag.getInt("startX"), tag.getInt("startZ"));
        return new SettlementDetails(start, tag.getString("structure"), tag.getInt("x"), tag.getInt("y"),
            tag.getInt("z"), tag.getInt("rgb"), tag.getLong("founded"), tag.getLong("seed"));
    }

    private static CompoundTag encode(SettlementDetails d) {
        var tag = new CompoundTag();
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
            state = new SettlementRegistry(next);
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
            view.details().ifPresentOrElse(d -> entry.put("details", encode(d)),
                () -> entry.putBoolean("legacy", true));
            entries.add(entry);
        }
        tag.put("settlements", entries);
        return tag;
    }
}
