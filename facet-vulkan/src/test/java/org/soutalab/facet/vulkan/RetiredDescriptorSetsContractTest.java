package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pairing the block and item families' completion-gated descriptor free is built from, pinned at the pure
 * store it turns on (audit-vulkan-core D2, those families' shape of it).
 * <p>
 * A set handle is unique only within its pool, so the free must be addressed by the (pool, set) pair: the same
 * handle retired from two pools is two retirements, and a drain must hand each pool exactly its own sets.
 */
class RetiredDescriptorSetsContractTest {

    @Test
    @DisplayName("retired sets drain grouped by their own pool, the pair being the identity")
    void retiredSetsDrainGroupedByPool() {
        RetiredDescriptorSets retired = new RetiredDescriptorSets();
        retired.add(100L, 7L);
        retired.add(200L, 7L);
        retired.add(100L, 9L);
        assertEquals(3, retired.size(), "the same handle in two pools is two retirements");
        Map<Long, long[]> byPool = retired.drainGrouped();
        assertEquals(0, retired.size(), "a drain hands everything off");
        assertArrayEquals(new long[] {7L, 9L}, byPool.get(100L), "pool 100 gets its two sets in order");
        assertArrayEquals(new long[] {7L}, byPool.get(200L), "pool 200 gets its own 7, not pool 100's");
        assertTrue(retired.drainGrouped().isEmpty(), "a second drain has nothing left to hand off");
    }

    @Test
    @DisplayName("a null pool or set handle is refused by name and stores nothing")
    void nullHandlesAreRefused() {
        RetiredDescriptorSets retired = new RetiredDescriptorSets();
        assertThrows(IllegalArgumentException.class, () -> retired.add(0L, 7L),
                "VK_NULL_HANDLE is not a pool the free can be addressed to");
        assertThrows(IllegalArgumentException.class, () -> retired.add(100L, 0L),
                "VK_NULL_HANDLE is not a set the free can hand back");
        assertEquals(0, retired.size(), "a refused pair is not stored");
        retired.add(100L, 7L);
        assertArrayEquals(new long[] {7L}, retired.drainGrouped().get(100L),
                "a real pair still retires and drains");

        VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets twin =
                new VulkanImmediateTextureRecordsPipeline.RetiredDescriptorSets();
        assertThrows(IllegalArgumentException.class, () -> twin.add(0L, 7L),
                "the textured twin refuses a null pool the same way");
        assertThrows(IllegalArgumentException.class, () -> twin.add(100L, 0L),
                "the textured twin refuses a null set the same way");
        assertEquals(0, twin.size(), "a refused twin pair is not stored");
    }

    @Test
    @DisplayName("a cleared retired store hands nothing off")
    void retiredSetsClearDropsEverything() {
        RetiredDescriptorSets retired = new RetiredDescriptorSets();
        retired.add(100L, 7L);
        retired.clear();
        assertEquals(0, retired.size());
        assertTrue(retired.drainGrouped().isEmpty(), "cleared pairs are not freed after their pool is gone");
    }
}
