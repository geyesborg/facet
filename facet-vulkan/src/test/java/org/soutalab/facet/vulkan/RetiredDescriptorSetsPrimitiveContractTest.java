package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * perfnext census #10: the retired-descriptor-set stores (the shared store used by the block, item and
 * particle immediate pipelines, and the textured pipeline's own copy of the same shape) kept their
 * (pool, set) pairs in {@code ArrayList<Long>}, so every retirement on the per-draw immediate path paid
 * two {@code Long} boxes and every drain boxed again while grouping. The pairs are now held in fastutil
 * {@link LongArrayList}s and grouped without boxing the handles. The semantics that must not move are:
 * the pair is the identity, a drain groups each pool's sets in retirement order, pools appear in
 * first-seen order, and a drain or a clear leaves nothing behind.
 */
class RetiredDescriptorSetsPrimitiveContractTest {

    private static Object fieldOf(Object target, Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    @Test
    @DisplayName("both retired-set stores hold their pairs in primitive long lists")
    void storesArePrimitiveLists() throws Exception {
        RetiredDescriptorSets shared = new RetiredDescriptorSets();
        assertTrue(fieldOf(shared, RetiredDescriptorSets.class, "pools") instanceof LongArrayList,
                "shared store pools must be a primitive long list");
        assertTrue(fieldOf(shared, RetiredDescriptorSets.class, "sets") instanceof LongArrayList,
                "shared store sets must be a primitive long list");
        VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets twin =
                new VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets();
        assertTrue(fieldOf(twin, VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets.class, "pools")
                        instanceof LongArrayList,
                "textured store pools must be a primitive long list");
        assertTrue(fieldOf(twin, VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets.class, "sets")
                        instanceof LongArrayList,
                "textured store sets must be a primitive long list");
    }

    @Test
    @DisplayName("a drain keeps first-seen pool order and retirement order within each pool")
    void drainPreservesOrder() {
        RetiredDescriptorSets retired = new RetiredDescriptorSets();
        retired.add(200L, 1L);
        retired.add(100L, 7L);
        retired.add(200L, 2L);
        retired.add(300L, 5L);
        retired.add(100L, 9L);
        Map<Long, long[]> byPool = retired.drainGrouped();
        List<Long> order = new ArrayList<Long>(byPool.keySet());
        assertEquals(java.util.Arrays.asList(200L, 100L, 300L), order, "pools keep first-seen order");
        assertArrayEquals(new long[] {1L, 2L}, byPool.get(200L));
        assertArrayEquals(new long[] {7L, 9L}, byPool.get(100L));
        assertArrayEquals(new long[] {5L}, byPool.get(300L));
        assertEquals(0, retired.size(), "a drain hands everything off");

        VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets twin =
                new VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets();
        twin.add(200L, 1L);
        twin.add(100L, 7L);
        twin.add(200L, 2L);
        Map<Long, long[]> twinByPool = twin.drainGrouped();
        assertEquals(java.util.Arrays.asList(200L, 100L),
                new ArrayList<Long>(twinByPool.keySet()), "the twin keeps the same first-seen order");
        assertArrayEquals(new long[] {1L, 2L}, twinByPool.get(200L));
        assertArrayEquals(new long[] {7L}, twinByPool.get(100L));
    }
}
