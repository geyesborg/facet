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

    void add(long pool, long set) {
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
        LongArrayList poolOrder = new LongArrayList();
        int[] counts = new int[this.sets.size()];
        int poolCount = 0;
        for (int i = 0; i < this.sets.size(); i++) {
            int idx = poolOrder.indexOf(this.pools.getLong(i));
            if (idx < 0) {
                poolOrder.add(this.pools.getLong(i));
                idx = poolCount++;
            }
            counts[idx]++;
        }
        long[][] buckets = new long[poolCount][];
        for (int p = 0; p < poolCount; p++) {
            buckets[p] = new long[counts[p]];
        }
        int[] filled = new int[poolCount];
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
