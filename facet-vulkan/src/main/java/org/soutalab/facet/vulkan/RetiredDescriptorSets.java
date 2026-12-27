package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Retired descriptor sets paired with the pool each was allocated from, in retirement order.
 * <p>
 * Two parallel primitive lists rather than a map: a set handle is unique only within its pool, so the pair is the
 * identity. Handles are stored unboxed ({@link LongArrayList}); retiring a set is on the per-draw immediate path,
 * so the previous {@code ArrayList<Long>} paid two {@code Long} boxes per retirement. {@link #drainGrouped()} is
 * the hand-off to the completion-gated free - one {@code vkFreeDescriptorSets} call per pool. The block and item
 * immediate pipelines share this store; the textured pipeline carries its own copy of the same shape (audit D2
 * was fixed per family, and each family's census counts its own retirements).
 */
final class RetiredDescriptorSets {
    private final LongArrayList pools = new LongArrayList();
    private final LongArrayList sets = new LongArrayList();
    // Drain grouping scratch, reused across drains: the pool-order, per-pool
    // count/fill and per-entry pool-index arrays were allocated fresh on
    // every drain. The per-entry index is recorded during the counting pass
    // so the fill pass needs no second linear pool scan per entry - the two
    // indexOf scans per entry were what made the reused-scratch shape
    // measure no faster than the fresh-allocation one (all-seats audit,
    // seat 126: mixed, 0.900x-1.542x normal). Only the returned map and its
    // bucket arrays are fresh per drain, since the caller owns those. The
    // store is render-thread confined and drainGrouped runs no callbacks, so
    // the scratch is never re-entered mid-drain. The textured pipeline's
    // twin store keeps the previous shape; this seat is the shared store.
    private long[] poolOrderScratch = new long[16];
    private int[] countsScratch = new int[16];
    private int[] filledScratch = new int[16];
    private int[] entryPoolScratch = new int[0];

    void add(long pool, long set) {
        if (pool == 0L) {
            throw new IllegalArgumentException("pool must name a descriptor pool, not VK_NULL_HANDLE");
        }
        if (set == 0L) {
            throw new IllegalArgumentException("set must name a descriptor set, not VK_NULL_HANDLE");
        }
        this.pools.add(pool);
        this.sets.add(set);
    }

    int size() {
        return this.sets.size();
    }

    void clear() {
        this.pools.clear();
        this.sets.clear();
    }

    /** Removes every pair and groups the set handles by pool, in first-seen pool order. */
    Map<Long, long[]> drainGrouped() {
        // Group without boxing the handles: first-seen pool order plus a
        // count per pool, recording each entry's pool index as it is
        // counted, then one fill pass over the recorded indices. The number
        // of distinct pools in a drain is small, so the counting pass's
        // linear pool lookup is not the cost here; the fill pass pays none.
        int size = this.sets.size();
        if (this.entryPoolScratch.length < size) {
            this.entryPoolScratch = new int[Math.max(size, this.entryPoolScratch.length * 2)];
        }
        int[] entryPool = this.entryPoolScratch;
        int poolCount = 0;
        for (int i = 0; i < size; i++) {
            long pool = this.pools.getLong(i);
            int idx = -1;
            for (int p = 0; p < poolCount; p++) {
                if (this.poolOrderScratch[p] == pool) {
                    idx = p;
                    break;
                }
            }
            if (idx < 0) {
                if (poolCount == this.poolOrderScratch.length) {
                    int capacity = poolCount * 2;
                    this.poolOrderScratch = java.util.Arrays.copyOf(this.poolOrderScratch, capacity);
                    this.countsScratch = java.util.Arrays.copyOf(this.countsScratch, capacity);
                    this.filledScratch = java.util.Arrays.copyOf(this.filledScratch, capacity);
                }
                idx = poolCount++;
                this.poolOrderScratch[idx] = pool;
                this.countsScratch[idx] = 0;
            }
            this.countsScratch[idx]++;
            entryPool[i] = idx;
        }
        long[][] buckets = new long[poolCount][];
        for (int p = 0; p < poolCount; p++) {
            buckets[p] = new long[this.countsScratch[p]];
            this.filledScratch[p] = 0;
        }
        for (int i = 0; i < size; i++) {
            int idx = entryPool[i];
            buckets[idx][this.filledScratch[idx]++] = this.sets.getLong(i);
        }
        this.pools.clear();
        this.sets.clear();
        Map<Long, long[]> drained = new LinkedHashMap<Long, long[]>();
        for (int p = 0; p < poolCount; p++) {
            drained.put(Long.valueOf(this.poolOrderScratch[p]), buckets[p]);
        }
        return drained;
    }
}
