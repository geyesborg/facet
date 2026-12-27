package org.soutalab.facet.impl.render.particle;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.world.World;

/**
 * Per-tick thread-safe spatial light cache for particles (issue #429 section 12).
 * <p>
 * Vanilla evaluates {@code World.getCombinedLight} for every particle every render pass. Dense emitters
 * (explosions, farms, rain, portals) place dozens of particles in the same block cell, paying redundant chunk
 * and lightmap lookups. This cache memoises packed lightmap values keyed by integer block coordinates for the
 * duration of one client tick and clears cleanly at {@link #advanceTick()}.
 * <p>
 * World/dimension safety: each stripe also remembers the world identity and dimension its entries belong to.
 * A lookup or store for a different world or dimension clears that stripe in the same locked section before
 * probing it, so an old world's value is never served in a new world or another dimension even when the tick
 * boundary (or a world-boundary clear) has not been reached yet. Entries never outlive their world's stripe
 * binding, and {@link #clear()} releases the retained world references as well as the maps.
 * <p>
 * Thread-safety: the store is striped over {@link #STRIPES} primitive {@link Long2IntOpenHashMap}s, each
 * guarded by its own lock, so both the client main thread and any allowlisted async particle worker can
 * query or prefetch light values without corrupting state. Striping keeps the previous
 * {@code ConcurrentHashMap} contract (including the concurrent readers/writers exercised by
 * {@code FacetParticleAsyncTest}) while removing the per-lookup {@code Long} key box and the per-store
 * key/value boxes the boxed map allocated: packed block positions are far outside the {@code Long} cache,
 * and packed light values are far outside the {@code Integer} cache. Entries beyond {@link #maxEntries}
 * bypass insertion rather than evicting, keeping the hot path bounded.
 * <p>
 * Stored values are packed combined-light values, which are non-negative by construction
 * ({@code skyLight << 20 | blockLight << 4}); {@link #MISS} ({@code -1}) is therefore free to serve as the
 * primitive miss sentinel, and negative values are never stored.
 */
public final class FacetParticleLightCache {

    /** Default per-tick block-cell capacity; covers dense particle clusters without unbounded heap growth. */
    public static final int DEFAULT_MAX_ENTRIES = 4096;

    /** Returned by {@link #lookup} on a miss or when disabled. Never a stored value (see class doc). */
    public static final int MISS = -1;

    /** Number of independently locked primitive stripes. A power of two so the stripe index is a mask. */
    private static final int STRIPES = 32;

    /** Namespace for the callers that do not pass a world (unit tests and unscoped light reads). */
    private static final Object UNSCOPED_WORLD = new Object();

    private final int maxEntries;
    private final Long2IntOpenHashMap[] stripes = new Long2IntOpenHashMap[STRIPES];
    private final Object[] stripeLocks = new Object[STRIPES];
    /** The world identity each stripe's entries belong to; guarded by the stripe lock. */
    private final Object[] stripeWorlds = new Object[STRIPES];
    /** The dimension each stripe's entries belong to; guarded by the stripe lock. */
    private final int[] stripeDimensions = new int[STRIPES];
    private final AtomicInteger sizeApprox = new AtomicInteger();
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong capped = new AtomicLong();
    private final AtomicLong tickGeneration = new AtomicLong();
    private volatile boolean enabled = true;

    public FacetParticleLightCache() {
        this(DEFAULT_MAX_ENTRIES);
    }

    public FacetParticleLightCache(int maxEntries) {
        this.maxEntries = Math.max(1, maxEntries);
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Long2IntOpenHashMap(64);
            stripes[i].defaultReturnValue(MISS);
            stripeLocks[i] = new Object();
            stripeWorlds[i] = UNSCOPED_WORLD;
            stripeDimensions[i] = Integer.MIN_VALUE;
        }
    }

    /** Packs integer block coordinates into the same 26/12/26-bit layout as Minecraft's {@code BlockPos.toLong()}. */
    public static long packBlockPos(int bx, int by, int bz) {
        return (((long) bx & 0x3FFFFFFL) << 38)
                | (((long) by & 0xFFFL) << 26)
                | ((long) bz & 0x3FFFFFFL);
    }

    private static int stripeIndex(long key) {
        long spread = key ^ (key >>> 32);
        return (int) spread & (STRIPES - 1);
    }

    private static Object worldKeyOf(World world) {
        return world == null ? UNSCOPED_WORLD : world;
    }

    private static int dimensionOf(World world) {
        return world == null || world.provider == null ? Integer.MIN_VALUE : world.provider.getDimension();
    }

    /**
     * Rebinds one stripe to {@code (worldKey, dimension)} if it still holds another world or
     * dimension's entries. Called under the stripe lock, so the clear and the subsequent probe
     * or insert are one atomic operation for this stripe.
     */
    private void bindStripeLocked(int stripe, Object worldKey, int dimension) {
        if (stripeWorlds[stripe] == worldKey && stripeDimensions[stripe] == dimension) {
            return;
        }
        Long2IntOpenHashMap map = stripes[stripe];
        int dropped = map.size();
        if (dropped != 0) {
            map.clear();
            sizeApprox.addAndGet(-dropped);
        }
        stripeWorlds[stripe] = worldKey;
        stripeDimensions[stripe] = dimension;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            clear();
        }
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * Returns the cached packed light for {@code (bx, by, bz)}, or {@link #MISS} when the caller
     * must compute it (a miss, or the cache is disabled). Split from {@link #store} so a hot
     * caller can compute directly on a miss instead of allocating a capturing supplier for
     * every query, hit or miss. A disabled cache records neither a hit nor a miss.
     */
    public int lookup(int bx, int by, int bz) {
        return lookupForWorld(UNSCOPED_WORLD, Integer.MIN_VALUE, bx, by, bz);
    }

    /**
     * World-aware form of {@link #lookup(int, int, int)}: entries are scoped to the world and
     * dimension they were stored for, so another world's or dimension's cached light is never returned.
     */
    public int lookup(World world, int bx, int by, int bz) {
        return lookupForWorld(worldKeyOf(world), dimensionOf(world), bx, by, bz);
    }

    int lookupForWorld(Object worldKey, int dimension, int bx, int by, int bz) {
        if (!enabled) {
            return MISS;
        }
        long key = packBlockPos(bx, by, bz);
        int stripe = stripeIndex(key);
        synchronized (stripeLocks[stripe]) {
            bindStripeLocked(stripe, worldKey, dimension);
            // Single probe: stripes default to MISS and negative values are never
            // stored, so get() returning MISS is exactly "absent" (stored 0 is a hit).
            int value = stripes[stripe].get(key);
            if (value != MISS) {
                hits.incrementAndGet();
                return value;
            }
        }
        misses.incrementAndGet();
        return MISS;
    }

    /**
     * Stores a value the caller computed after a {@link #lookup} miss, subject to the same
     * capacity bound as {@link #getOrCompute}. No-op when disabled or for negative values
     * (never valid packed light, see class doc); a racing store for the same cell keeps the
     * first value, as {@code putIfAbsent} did before.
     */
    public void store(int bx, int by, int bz, int packedLight) {
        storeForWorld(UNSCOPED_WORLD, Integer.MIN_VALUE, bx, by, bz, packedLight);
    }

    /** World-aware form of {@link #store(int, int, int, int)}. */
    public void store(World world, int bx, int by, int bz, int packedLight) {
        storeForWorld(worldKeyOf(world), dimensionOf(world), bx, by, bz, packedLight);
    }

    void storeForWorld(Object worldKey, int dimension, int bx, int by, int bz, int packedLight) {
        if (!enabled || packedLight < 0) {
            return;
        }
        if (putIfAbsent(packBlockPos(bx, by, bz), packedLight, worldKey, dimension)) {
            sizeApprox.incrementAndGet();
        }
    }

    /**
     * Returns the cached packed light for {@code (bx, by, bz)}, or computes and caches it via
     * {@code lightLookup} on a miss. When disabled, invokes {@code lightLookup} directly.
     */
    public int getOrCompute(int bx, int by, int bz, IntSupplier lightLookup) {
        return getOrComputeForWorld(UNSCOPED_WORLD, Integer.MIN_VALUE, bx, by, bz, lightLookup);
    }

    /** World-aware form of {@link #getOrCompute(int, int, int, IntSupplier)}. */
    public int getOrCompute(World world, int bx, int by, int bz, IntSupplier lightLookup) {
        return getOrComputeForWorld(worldKeyOf(world), dimensionOf(world), bx, by, bz, lightLookup);
    }

    int getOrComputeForWorld(Object worldKey, int dimension, int bx, int by, int bz,
            IntSupplier lightLookup) {
        int existing = lookupForWorld(worldKey, dimension, bx, by, bz);
        if (existing != MISS) {
            return existing;
        }
        int value = lightLookup.getAsInt();
        storeForWorld(worldKey, dimension, bx, by, bz, value);
        return value;
    }

    /**
     * Stores a precomputed packed light value for {@code (bx, by, bz)} (for example, from an async prefetch pass).
     */
    public void prefetch(int bx, int by, int bz, int packedLight) {
        prefetchForWorld(UNSCOPED_WORLD, Integer.MIN_VALUE, bx, by, bz, packedLight);
    }

    /** World-aware form of {@link #prefetch(int, int, int, int)}. */
    public void prefetch(World world, int bx, int by, int bz, int packedLight) {
        prefetchForWorld(worldKeyOf(world), dimensionOf(world), bx, by, bz, packedLight);
    }

    void prefetchForWorld(Object worldKey, int dimension, int bx, int by, int bz, int packedLight) {
        if (!enabled || packedLight < 0) {
            return;
        }
        if (putIfAbsent(packBlockPos(bx, by, bz), packedLight, worldKey, dimension)) {
            sizeApprox.incrementAndGet();
        }
    }

    private boolean putIfAbsent(long key, int value, Object worldKey, int dimension) {
        int stripe = stripeIndex(key);
        synchronized (stripeLocks[stripe]) {
            bindStripeLocked(stripe, worldKey, dimension);
            if (sizeApprox.get() >= maxEntries) {
                capped.incrementAndGet();
                return false;
            }
            Long2IntOpenHashMap map = stripes[stripe];
            // One probe on the insert path (the per-cell-per-tick store after a
            // lookup miss): put answers the previous value, and the stripes
            // default to MISS while negative values are never stored (store and
            // prefetch refuse them), so MISS is exactly "was absent". A duplicate
            // store - only a race between lookup and store, or a prefetch of a
            // cached cell - restores the first value under the same stripe lock
            // every reader takes, so the overwrite is never observable; that
            // rare path pays the second probe instead of the insert path.
            // (fastutil 7.1 has no primitive putIfAbsent; the boxed Map default
            // would allocate and probe twice.)
            int previous = map.put(key, value);
            if (previous != MISS) {
                map.put(key, previous);
                return false;
            }
            return true;
        }
    }

    /** Invalidates all cached light entries at a client tick boundary. */
    public void advanceTick() {
        tickGeneration.incrementAndGet();
        clear();
    }

    public void clear() {
        for (int i = 0; i < STRIPES; i++) {
            synchronized (stripeLocks[i]) {
                stripes[i].clear();
                stripeWorlds[i] = UNSCOPED_WORLD;
                stripeDimensions[i] = Integer.MIN_VALUE;
            }
        }
        sizeApprox.set(0);
    }

    public int size() {
        int total = 0;
        for (int i = 0; i < STRIPES; i++) {
            synchronized (stripeLocks[i]) {
                total += stripes[i].size();
            }
        }
        return total;
    }

    public long hits() {
        return hits.get();
    }

    public long misses() {
        return misses.get();
    }

    public long capped() {
        return capped.get();
    }

    public long tickGeneration() {
        return tickGeneration.get();
    }

    public void resetCounters() {
        hits.set(0);
        misses.set(0);
        capped.set(0);
    }

    public String summary() {
        return "particleLightCache enabled=" + enabled
                + " size=" + size()
                + " hits=" + hits()
                + " misses=" + misses()
                + " capped=" + capped();
    }
}
