package io.github.villagernations.core.domain;

import io.github.villagernations.api.model.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** One server-thread index. Initial surveys never request terrain outside the center's 3x3 area. */
public final class Territories {
    public static final int LIMIT = 64;
    public static final int BATCH = 8;
    private static final int SURVEY_SIZE = 9;
    // Row-major survey indices sorted by Manhattan distance, then ascending X and Z.
    private static final int[] ALTERNATIVES = {3, 1, 7, 5, 0, 6, 2, 8};
    private static final int WORLD_EDGE = 1_875_000;

    /** Empty optional means unavailable. A present zero is a surveyed empty chunk. */
    public record Evidence(int beds, boolean landmark) {
        public Evidence {
            if (beds < 0 || beds > LIMIT) throw new IllegalArgumentException("Invalid housing");
        }
    }

    /** Values in row-major order: zero for no evidence, otherwise one plus the bed count. */
    public record Saved(long due, boolean initialized, List<Integer> sites, List<ChunkKey> land) {
        public Saved {
            sites = List.copyOf(sites);
            land = List.copyOf(land);
            if (due < 0 || sites.size() != SURVEY_SIZE || sites.stream().anyMatch(i -> i < 0 || i > LIMIT + 1)
                    || land.size() > LIMIT || (!initialized && !land.isEmpty())) {
                throw new IllegalArgumentException("Invalid territory");
            }
        }
    }

    private static final class Estate {
        final ChunkKey center;
        final ChunkKey structureStart;
        final int drive;
        final LinkedHashSet<ChunkKey> land = new LinkedHashSet<>();
        final int[] sites = new int[SURVEY_SIZE];
        long due;
        boolean initialized;

        Estate(SettlementDetails details) {
            center = details.centerChunk();
            structureStart = details.origin() == SettlementDetails.Origin.ARTIFICIAL ? center : details.start();
            drive = Politics.expansionism(details.personalitySeed());
            due = details.foundedAtTick();
        }

        ChunkKey site(int i) {
            return offset(center, i % 3 - 1, i / 3 - 1);
        }

        boolean inSurvey(ChunkKey key) {
            return center.dimensionId().equals(key.dimensionId())
                && Math.abs((long) key.chunkX() - center.chunkX()) <= 1
                && Math.abs((long) key.chunkZ() - center.chunkZ()) <= 1;
        }
    }

    private final Map<ChunkKey, SettlementId> owners = new HashMap<>();
    private final Map<SettlementId, Estate> estates = new HashMap<>();
    private final Map<ChunkKey, Integer> pendingCenters = new HashMap<>();
    private final SimulationScheduler scheduler = new SimulationScheduler();

    void register(SettlementId id, SettlementDetails details, Saved saved) {
        var estate = new Estate(details);
        if (saved != null) {
            estate.due = saved.due();
            estate.initialized = saved.initialized();
            for (int i = 0; i < SURVEY_SIZE; i++) estate.sites[i] = saved.sites().get(i);
            // The save order is the acquisition order, so every prefix must be connected.
            for (var key : saved.land()) {
                if (!claim(id, estate, key)) throw new IllegalArgumentException("Invalid or duplicate claim");
            }
        }
        estates.put(id, estate);
        if (!estate.initialized) pendingCenters.merge(estate.center, 1, Integer::sum);
        scheduler.schedule(new SimulationScheduler.Task(estate.due, id));
    }

    public Saved save(SettlementId id) {
        var e = Objects.requireNonNull(estates.get(id));
        return new Saved(e.due, e.initialized, Arrays.stream(e.sites).boxed().toList(), List.copyOf(e.land));
    }

    public Optional<TerritoryView> owner(ChunkKey key) {
        return Optional.ofNullable(owners.get(Objects.requireNonNull(key))).map(id -> new TerritoryView(key, id));
    }

    int count(SettlementId id) {
        var estate = estates.get(id);
        return estate == null ? 0 : estate.land.size();
    }

    public List<ChunkKey> land(SettlementId id) {
        var e = estates.get(Objects.requireNonNull(id));
        return e == null ? List.of() : List.copyOf(e.land);
    }

    /** At most four indexed probes per owned chunk. No terrain queries. */
    public boolean adjacent(SettlementId first, SettlementId second) {
        var estate = estates.get(first);
        if (estate == null) return false;
        for (var key : estate.land) {
            for (var neighbor : neighbors(key)) if (second.equals(owners.get(neighbor))) return true;
        }
        return false;
    }

    private static ChunkKey offset(ChunkKey key, int x, int z) {
        return new ChunkKey(key.dimensionId(), key.chunkX() + x, key.chunkZ() + z);
    }

    public static List<ChunkKey> neighbors(ChunkKey key) {
        return List.of(offset(key, -1, 0), offset(key, 0, -1), offset(key, 0, 1), offset(key, 1, 0));
    }

    private static boolean inside(ChunkKey k) {
        return k.chunkX() >= -WORLD_EDGE && k.chunkX() < WORLD_EDGE
            && k.chunkZ() >= -WORLD_EDGE && k.chunkZ() < WORLD_EDGE;
    }

    private boolean claim(SettlementId id, Estate e, ChunkKey key) {
        if (!inside(key) || e.land.size() >= LIMIT || owners.containsKey(key)) return false;
        if (e.land.isEmpty() ? !e.inSurvey(key) : neighbors(key).stream().noneMatch(e.land::contains)) return false;
        owners.put(key, id);
        e.land.add(key);
        return true;
    }

    private boolean claimStart(SettlementId id, Estate e) {
        if (claim(id, e, e.center)) return true;
        for (int i : ALTERNATIVES) {
            if (e.sites[i] == 0) continue;
            var site = e.site(i);
            if (!pendingCenters.containsKey(site) && claim(id, e, site)) return true;
        }
        // A known structure start is weaker evidence than a surveyed landmark.
        return !e.structureStart.equals(e.center) && !pendingCenters.containsKey(e.structureStart)
            && claim(id, e, e.structureStart);
    }

    /** Stop only between complete transactions. Missed intervals do not earn extra claims. */
    public int tick(long now, long grace, int interval, boolean expand,
                    Function<SettlementId, PopulationView> census, Function<ChunkKey, Optional<Evidence>> survey,
                    BooleanSupplier timeLeft) {
        if (interval <= 0 || grace < 0) throw new IllegalArgumentException("Invalid timing");
        int processed = 0;
        while (processed < BATCH && (processed == 0 || timeLeft.getAsBoolean())) {
            var task = scheduler.poll(now);
            if (task == null) break;
            var id = task.id();
            var e = estates.get(id);
            try {
                var population = census.apply(id);
                update(id, e, population, population.status(now, grace), expand, survey);
                e.due = Math.addExact(now, interval);
                processed++;
            } finally {
                scheduler.schedule(new SimulationScheduler.Task(e.due, id));
            }
        }
        return processed;
    }

    private void update(SettlementId id, Estate e, PopulationView population, PopulationView.Status status,
                        boolean expand, Function<ChunkKey, Optional<Evidence>> survey) {
        boolean initial = !e.initialized;
        if (status != PopulationView.Status.DESTROYED && (e.land.isEmpty() || (expand && e.land.size() < LIMIT))) {
            for (int i = 0; i < SURVEY_SIZE; i++) {
                var observed = survey.apply(e.site(i));
                if (observed.isEmpty()) continue;
                var point = observed.get();
                e.sites[i] = point.beds() > 0 || point.landmark() ? 1 + point.beds() : 0;
            }
        }
        if (initial) {
            pendingCenters.compute(e.center, (k, n) -> n == 1 ? null : n - 1);
            e.initialized = true;
        }
        if (status == PopulationView.Status.DESTROYED) {
            e.land.forEach(owners::remove);
            e.land.clear();
            return;
        }
        if (e.land.isEmpty()) {
            if (!claimStart(id, e)) return;
            // Flood through observed sites only. Other pending centers have priority over landmarks.
            boolean added;
            do {
                added = false;
                for (int i = 0; i < SURVEY_SIZE; i++) {
                    if (e.sites[i] == 0) continue;
                    var site = e.site(i);
                    if (!pendingCenters.containsKey(site)) added |= claim(id, e, site);
                }
            } while (added);
            return;
        }
        if (!expand || population.total() == 0 || e.land.size() == LIMIT) return;
        int beds = 0;
        for (int i = 0; i < SURVEY_SIZE; i++) {
            if (e.sites[i] > 0 && e.land.contains(e.site(i))) beds += e.sites[i] - 1;
        }
        // Each two to four residents or homes support another chunk, depending on expansion drive.
        int demand = 1 + (Math.max(population.total(), beds) + 1) / (4 - e.drive / 34);
        if (e.land.size() < demand) expand(id, e);
    }

    private void expand(SettlementId id, Estate e) {
        ChunkKey best = null;
        int bestScore = Integer.MIN_VALUE;
        var seen = new HashSet<ChunkKey>();
        for (var owned : e.land) {
            for (var key : neighbors(owned)) {
                if (!inside(key) || owners.containsKey(key) || pendingCenters.containsKey(key) || !seen.add(key)) continue;
                int dx = key.chunkX() - e.center.chunkX();
                int dz = key.chunkZ() - e.center.chunkZ();
                int score = -Math.abs(dx) - Math.abs(dz);
                if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1 && e.sites[4 + dz * 3 + dx] > 0) score += 12;
                for (var neighbor : neighbors(key)) {
                    var other = owners.get(neighbor);
                    if (other != null) score += id.equals(other) ? 2 : -3;
                }
                // Stable acquisition order and cardinal order break ties.
                if (score > bestScore) {
                    bestScore = score;
                    best = key;
                }
            }
        }
        if (best != null) claim(id, e, best);
    }

    /** Explicit administrator audit, never run in the tick loop. */
    public boolean valid() {
        int count = 0;
        var pending = new HashMap<ChunkKey, Integer>();
        for (var row : estates.entrySet()) {
            var e = row.getValue();
            if (!scheduler.contains(new SimulationScheduler.Task(e.due, row.getKey())) || e.land.size() > LIMIT) return false;
            if (!e.initialized) pending.merge(e.center, 1, Integer::sum);
            var reached = new HashSet<ChunkKey>();
            for (var k : e.land) {
                if (!row.getKey().equals(owners.get(k)) || !inside(k)) return false;
                if (reached.isEmpty() ? !e.inSurvey(k) : neighbors(k).stream().noneMatch(reached::contains)) return false;
                reached.add(k);
                count++;
            }
        }
        return count == owners.size() && scheduler.size() == estates.size() && pending.equals(pendingCenters);
    }
}
