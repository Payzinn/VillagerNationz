package io.github.villagernations.forge.persistence;

import io.github.villagernations.api.model.PlayerId;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.core.domain.Reputation;
import io.github.villagernations.core.domain.SettlementRegistry;
import java.util.*;
import net.minecraft.nbt.*;

final class ReputationTags {
    private ReputationTags() {}

    static void write(CompoundTag root, Reputation ledger) {
        root.putLong("reputationSequence", ledger.sequence());
        var rows = new ListTag();
        ledger.snapshot().entrySet().stream().sorted(Comparator
            .comparing((Map.Entry<Reputation.Pair, Reputation.Entry> e) -> e.getKey().settlement().value())
            .thenComparing(e -> e.getKey().player().value())).forEach(e -> {
                var tag = new CompoundTag();
                var value = e.getValue();
                tag.putUUID("player", e.getKey().player().value());
                tag.putUUID("settlement", e.getKey().settlement().value());
                tag.putInt("score", value.score());
                tag.putLong("tick", value.tick());
                tag.putInt("trades", value.trades());
                tag.putInt("gifts", value.gifts());
                tag.putBoolean("cured", value.cured());
                tag.putBoolean("defended", value.defended());
                var events = new ListTag();
                value.events().stream().sorted().forEach(id -> events.add(NbtUtils.createUUID(id)));
                tag.put("events", events);
                rows.add(tag);
            });
        root.put("reputations", rows);
    }

    private static boolean flag(CompoundTag tag, String key) {
        if (!tag.contains(key, Tag.TAG_BYTE) || (tag.getByte(key) & ~1) != 0) {
            throw new IllegalArgumentException("Invalid reputation flag");
        }
        return tag.getBoolean(key);
    }

    static void read(CompoundTag root, SettlementRegistry state) {
        if (!root.contains("reputationSequence", Tag.TAG_LONG) || !(root.get("reputations") instanceof ListTag rows)
                || (!rows.isEmpty() && rows.getElementType() != Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Missing reputation ledger");
        }
        var entries = new HashMap<Reputation.Pair, Reputation.Entry>();
        for (int i = 0; i < rows.size(); i++) {
            var tag = rows.getCompound(i);
            if (!tag.hasUUID("player") || !tag.hasUUID("settlement") || !tag.contains("tick", Tag.TAG_LONG)
                    || !tag.contains("score", Tag.TAG_INT) || !tag.contains("trades", Tag.TAG_INT)
                    || !tag.contains("gifts", Tag.TAG_INT)) throw new IllegalArgumentException("Malformed reputation");
            var key = new Reputation.Pair(new PlayerId(tag.getUUID("player")), new SettlementId(tag.getUUID("settlement")));
            if (state.find(key.settlement()).isEmpty() || entries.containsKey(key)) {
                throw new IllegalArgumentException("Unknown settlement or duplicate reputation");
            }
            var events = new HashSet<UUID>();
            for (var event : tag.getList("events", Tag.TAG_INT_ARRAY)) {
                if (!events.add(NbtUtils.loadUUID(event))) throw new IllegalArgumentException("Duplicate event");
            }
            entries.put(key, new Reputation.Entry(tag.getInt("score"), tag.getLong("tick"), tag.getInt("trades"),
                tag.getInt("gifts"), flag(tag, "cured"), flag(tag, "defended"), events));
        }
        state.reputation().restore(root.getLong("reputationSequence"), entries);
    }
}
