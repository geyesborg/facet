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
    // Drain grouping scratch, reused across drains: the pool order list and the
    // per-pool count/fill arrays were allocated fresh on every drain (the count
    // array sized to the whole drain and zeroed, though only the first
    // poolCount entries are ever read). Only the returned map and its bucket
    // arrays are fresh per drain, since the caller owns those. The store is
    // render-thread confined and drainGrouped runs no callbacks, so the
    // scratch is never re-entered mid-drain.
    private final LongArrayList poolOrderScratch = new LongArrayList();
    private int[] countsScratch = new int[0];
    private int[] filledScratch = new int[0];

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
        // Group without boxing the handles: first-seen pool order plus a count per pool, then one fill pass.
        // The number of distinct pools in a drain is small, so the linear pool lookup is not the cost here.
        LongArrayList poolOrder = this.poolOrderScratch;
        poolOrder.clear();
        if (this.countsScratch.length < this.sets.size()) {
            int capacity = Math.max(this.sets.size(), this.countsScratch.length * 2);
            this.countsScratch = new int[capacity];
            this.filledScratch = new int[capacity];
        }
        int[] counts = this.countsScratch;
        int poolCount = 0;
        for (int i = 0; i < this.sets.size(); i++) {
            int idx = poolOrder.indexOf(this.pools.getLong(i));
            if (idx < 0) {
                poolOrder.add(this.pools.getLong(i));
                idx = poolCount++;
                counts[idx] = 1;
            } else {
                counts[idx]++;
            }
        }
        long[][] buckets = new long[poolCount][];
        int[] filled = this.filledScratch;
        for (int p = 0; p < poolCount; p++) {
            buckets[p] = new long[counts[p]];
            filled[p] = 0;
        }
        for (int i = 0; i < this.sets.size(); i++) {
            int idx = poolOrder.indexOf(this.pools.getLong(i));
            buckets[idx][filled[idx]++] = this.sets.getLong(i);
        }
        this.pools.clear();
        this.sets.clear();
        Map<Long, long[]> drained = new LinkedHashMap<Long, long[]>();
        for (int p = 0; p < poolCount; p++) {
            drained.put(Long.valueOf(poolOrder.getLong(p)), buckets[p]);
        }
        return drained;
    }
}
