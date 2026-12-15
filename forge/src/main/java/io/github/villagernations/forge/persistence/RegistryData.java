package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.api.model.WorldSnapshot;
import io.github.villagernations.core.port.WorldRepository;
import io.github.villagernations.core.validation.RegistryValidation;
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
    public static final int SCHEMA_VERSION = 1;
    private static final String KEY = "villagernations";
    private WorldSnapshot state;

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
        if (!tag.contains("schemaVersion", Tag.TAG_INT) || tag.getInt("schemaVersion") != SCHEMA_VERSION) {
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
            views.add(new SettlementView(new SettlementId(entry.getUUID("id")), entry.getString("name")));
        }
        var result = new RegistryData();
        result.state = new WorldSnapshot(tag.getUUID("worldId"), tag.getLong("createdAtTick"), views);
        RegistryValidation.requireValid(result.state);
        return result;
    }

    @Override
    public Optional<WorldSnapshot> load() {
        return Optional.ofNullable(state);
    }

    @Override
    public void save(WorldSnapshot next) {
        RegistryValidation.requireValid(next);
        if (!next.equals(state)) {
            state = next;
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
            entries.add(entry);
        }
        tag.put("settlements", entries);
        return tag;
    }
}
