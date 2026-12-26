package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.ChunkKey;
import io.github.villagernations.api.model.SettlementDetails;
import io.github.villagernations.api.model.SettlementId;
import io.github.villagernations.api.model.SettlementView;
import io.github.villagernations.api.model.WorldSnapshot;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Server-thread aggregate. Immutable values are shared with readers, indexes never escape. */
public final class SettlementRegistry {
    private record Origin(ChunkKey start, String structure) {}
    private record Region(String dimension, int x, int z) {
        // One 512-block cell plus its eight neighbors for local palette selection.
        static Region of(SettlementDetails d) {
            return new Region(d.start().dimensionId(), d.x() >> 9, d.z() >> 9);
        }
    }

    private static final List<String> ROOTS = List.of("Дубо", "Злато", "Бело", "Черно", "Светло",
        "Ясно", "Ново", "Северо", "Красно", "Тихо", "Сосно", "Зелено");
    private static final List<String> ENDINGS = List.of("горье", "дол", "речье", "град", "бор", "лесье", "озёрье", "поле");
    private static final List<Integer> COLORS = List.of(0xc43c39, 0x377eb8, 0x4daf4a, 0xff9f22,
        0x974aba, 0x00b8ae, 0xe7d641, 0xe46fab, 0x744523, 0x38458f, 0x738281, 0xb7e470);

    private final UUID world;
    private final long created;
    private final List<SettlementView> entries = new ArrayList<>();
    private final Map<SettlementId, Integer> byId = new HashMap<>();
    private final Map<Origin, SettlementId> origins = new HashMap<>();
    private final Map<ChunkKey, List<SettlementView>> centers = new HashMap<>();
    private final Map<Region, Set<Integer>> palette = new HashMap<>();
    private final Set<String> names = new HashSet<>();
    private final Map<String, Integer> suffixes = new HashMap<>();

    private final Territories territories = new Territories();
    private final GuardBook guardBook = new GuardBook();

    public GuardBook guardBook() { return guardBook; }

    private final Reputation reputation = new Reputation();

    private final Diplomacy diplomacy = new Diplomacy(this);

    public Diplomacy diplomacy() { return diplomacy; }

    public Reputation reputation() { return reputation; }

    public Territories territories() { return territories; }

    public SettlementRegistry(WorldSnapshot snapshot) {
        this(snapshot, Map.of());
    }

    public SettlementRegistry(WorldSnapshot snapshot, Map<SettlementId, Territories.Saved> saved) {
        world = snapshot.worldId();
        created = snapshot.createdAtTick();
        for (var view : snapshot.settlements()) insert(view, saved.get(view.id()));
    }

    private void insert(SettlementView view, Territories.Saved saved) {
        if (byId.containsKey(view.id()) || (view.details().isPresent() && names.contains(view.name()))) {
            throw new IllegalArgumentException("Duplicate settlement");
        }
        view.details().ifPresent(d -> {
            if (origins.putIfAbsent(new Origin(d.start(), d.structure()), view.id()) != null) {
                throw new IllegalArgumentException("Duplicate origin");
            }
            territories.register(view.id(), d, saved);
            diplomacy.register(view, d);
            centers.computeIfAbsent(d.centerChunk(), key -> new ArrayList<>()).add(view);
            palette.computeIfAbsent(Region.of(d), key -> new HashSet<>()).add(d.rgb());
        });
        byId.put(view.id(), entries.size());
        entries.add(view);
        names.add(view.name());
    }

    public UUID worldId() {
        return world;
    }

    public Optional<SettlementId> origin(ChunkKey start, String key) {
        return Optional.ofNullable(origins.get(new Origin(start, key)));
    }

    public WorldSnapshot snapshot() {
        return new WorldSnapshot(world, created, entries);
    }

    public Optional<SettlementView> find(SettlementId id) {
        return Optional.ofNullable(byId.get(Objects.requireNonNull(id))).map(entries::get);
    }

    public int size() {
        return entries.size();
    }

    /** Returns only the requested range in insertion order. */
    public List<SettlementView> range(int from, int to) {
        return List.copyOf(entries.subList(from, to));
    }

    public List<SettlementView> centeredIn(ChunkKey key) {
        return List.copyOf(centers.getOrDefault(Objects.requireNonNull(key), List.of()));
    }

    /** Stable across discovery order. No distance heuristic merges neighboring starts. */
    public Optional<SettlementView> register(VillageSite site, long tick) {
        return register(site, tick, SettlementDetails.Origin.NATURAL);
    }

    public Optional<SettlementView> register(VillageSite site, long tick, SettlementDetails.Origin kind) {
        var existing = origins.get(new Origin(site.start(), site.structure()));
        if (existing != null) return Optional.empty();
        var start = site.start();
        String key = world + "|" + start.dimensionId() + "|" + start.chunkX() + "|" + start.chunkZ() + "|" + site.structure();
        var uuid = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        long seed = uuid.getLeastSignificantBits() ^ uuid.getMostSignificantBits();
        var details = new SettlementDetails(start, site.structure(), site.x(), site.y(), site.z(),
            color(site, seed), tick, seed, kind);
        var view = new SettlementView(new SettlementId(uuid), uniqueName(seed), Optional.of(details));
        insert(view, null);
        return Optional.of(view);
    }

    private String uniqueName(long seed) {
        String base = ROOTS.get(Math.floorMod(seed, ROOTS.size()))
            + ENDINGS.get(Math.floorMod(seed >> 16, ENDINGS.size()));
        if (!names.contains(base)) return base;
        int n = suffixes.getOrDefault(base, 2);
        while (names.contains(base + "-" + n)) n++;
        suffixes.put(base, n + 1);
        return base + "-" + n;
    }

    private int color(VillageSite site, long seed) {
        Set<Integer> used = new HashSet<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                used.addAll(palette.getOrDefault(new Region(site.start().dimensionId(),
                    (site.x() >> 9) + dx, (site.z() >> 9) + dz), Set.of()));
            }
        }
        int first = Math.floorMod(seed, COLORS.size());
        for (int i = 0; i < COLORS.size(); i++) {
            int rgb = COLORS.get((first + i) % COLORS.size());
            if (!used.contains(rgb)) return rgb;
        }
        // Dense clusters can exhaust the palette. Keep RGB unique locally where possible.
        int fallback = (int) seed & 0xffffff;
        for (int i = 0; i < used.size() && used.contains(fallback); i++) {
            fallback = (fallback + 1) & 0xffffff;
        }
        return fallback;
    }
}
