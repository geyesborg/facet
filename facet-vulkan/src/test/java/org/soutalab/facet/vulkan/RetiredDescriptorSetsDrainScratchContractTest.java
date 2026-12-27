package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 126 (#1822): {@code drainGrouped} allocated its grouping scratch
 * fresh on every drain in both retired-set stores (the shared store and the
 * textured pipeline's twin) - a pool-order list, a count array sized to the
 * whole drain and zeroed though only the first poolCount entries are read,
 * and a fill array. The scratch is now held by the store and reused across
 * drains; only the returned map and its bucket arrays stay fresh, since the
 * caller owns those. The semantics that must not move: first-seen pool
 * order, retirement order within each pool, exact counts when a later drain
 * has fewer pools or larger buckets than the drain that grew the scratch
 * (no stale count or fill position leaks across drains), and a drain or
 * clear leaving nothing behind.
 */
class RetiredDescriptorSetsDrainScratchContractTest {

    private static Object fieldOf(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    @Test
    @DisplayName("repeated drains reuse the scratch and never leak stale counts")
    void repeatedDrainsReuseScratchExactly() throws Exception {
        RetiredDescriptorSets retired = new RetiredDescriptorSets();
        Object poolOrder = fieldOf(retired, "poolOrderScratch");
        Object counts = fieldOf(retired, "countsScratch");
        Object filled = fieldOf(retired, "filledScratch");

        // First drain: many pools, one set each - grows the scratch wide.
        for (long pool = 100L; pool < 108L; pool++) {
            retired.add(pool, pool + 1000L);
        }
        Map<Long, long[]> wide = retired.drainGrouped();
        assertEquals(Arrays.asList(100L, 101L, 102L, 103L, 104L, 105L, 106L, 107L),
                new ArrayList<Long>(wide.keySet()), "pools keep first-seen order");
        for (long pool = 100L; pool < 108L; pool++) {
            assertArrayEquals(new long[] {pool + 1000L}, wide.get(pool));
        }
        assertEquals(0, retired.size(), "a drain hands everything off");

        // Second drain: fewer pools, larger buckets - a stale count of 1 from
        // the wide drain must not truncate or pad these buckets.
        retired.add(200L, 1L);
        retired.add(300L, 7L);
        retired.add(200L, 2L);
        retired.add(200L, 3L);
        retired.add(300L, 9L);
        Map<Long, long[]> narrow = retired.drainGrouped();
        assertEquals(Arrays.asList(200L, 300L), new ArrayList<Long>(narrow.keySet()));
        assertArrayEquals(new long[] {1L, 2L, 3L}, narrow.get(200L),
                "retirement order within the pool, exact bucket size");
        assertArrayEquals(new long[] {7L, 9L}, narrow.get(300L));

        // The scratch is the same storage across drains (the pool-order,
        // count and fill arrays are sized by distinct pools, so the wide
        // drain fits the starting capacity; the per-entry index array is
        // the one sized by the drain), and the returned map and buckets
        // are fresh: mutating one drain's bucket touches no other.
        assertSame(poolOrder, fieldOf(retired, "poolOrderScratch"),
                "pool-order scratch is reused, not allocated per drain");
        assertSame(counts, fieldOf(retired, "countsScratch"),
                "count scratch is reused across drains");
        assertSame(filled, fieldOf(retired, "filledScratch"),
                "fill scratch is reused across drains");
        Object entryPool = fieldOf(retired, "entryPoolScratch");
        narrow.get(200L)[0] = -1L;
        assertArrayEquals(new long[] {1100L}, wide.get(100L),
                "an earlier drain's buckets are independent of later drains");

        // Third drain: one pool, more sets than the per-entry scratch
        // capacity the wide drain set, so it grows - answers stay exact.
        for (long set = 1L; set <= 20L; set++) {
            retired.add(400L, set);
        }
        Map<Long, long[]> grown = retired.drainGrouped();
        long[] expected = new long[20];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = i + 1L;
        }
        assertArrayEquals(expected, grown.get(400L));
        assertNotSame(entryPool, fieldOf(retired, "entryPoolScratch"),
                "per-entry scratch grows past the earlier capacity");
        assertSame(poolOrder, fieldOf(retired, "poolOrderScratch"));

        // Empty and post-clear drains hand nothing off.
        assertTrue(retired.drainGrouped().isEmpty(), "an empty drain stays empty");
        retired.add(500L, 1L);
        retired.clear();
        assertTrue(retired.drainGrouped().isEmpty(), "cleared pairs are not handed off");
    }

    @Test
    @DisplayName("the textured twin reuses its drain scratch the same way")
    void twinRepeatedDrainsReuseScratchExactly() throws Exception {
        VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets twin =
                new VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets();
        Object poolOrder = fieldOf(twin, "poolOrderScratch");

        for (long pool = 100L; pool < 106L; pool++) {
            twin.add(pool, pool + 1000L);
        }
        Map<Long, long[]> wide = twin.drainGrouped();
        assertEquals(Arrays.asList(100L, 101L, 102L, 103L, 104L, 105L),
                new ArrayList<Long>(wide.keySet()), "twin pools keep first-seen order");

        twin.add(200L, 1L);
        twin.add(200L, 2L);
        twin.add(300L, 7L);
        twin.add(200L, 3L);
        Map<Long, long[]> narrow = twin.drainGrouped();
        assertEquals(Arrays.asList(200L, 300L), new ArrayList<Long>(narrow.keySet()));
        assertArrayEquals(new long[] {1L, 2L, 3L}, narrow.get(200L),
                "no stale count from the wide drain truncates the bucket");
        assertArrayEquals(new long[] {7L}, narrow.get(300L));
        assertSame(poolOrder, fieldOf(twin, "poolOrderScratch"),
                "twin pool-order scratch is reused, not allocated per drain");
        assertTrue(twin.drainGrouped().isEmpty(), "a second twin drain has nothing left");
        List<Long> order = new ArrayList<Long>(wide.keySet());
        assertEquals(6, order.size(), "the earlier twin drain is unchanged by later drains");
    }
}
