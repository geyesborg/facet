package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hal.SlabAllocator;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Execution contracts for the #1626 merged completion currency on dedicated (oversized) slab frees.
 * A dedicated free is a {@code vkFreeMemory} - a VA unmap - so it may only run once BOTH the timeline
 * currency AND the frame scheduler's completed submit sequence have passed the values keyed at
 * release time. The 1879 seat hunt showed the timeline half alone is insufficient: fence-confirmed
 * direct frames and submissions that never allocate a timeline value can still sample the texture
 * while the timeline counter has moved past the release key, which is the font-atlas GPUVM fault.
 * These tests execute the production gate and the real allocator collection path device-free.
 */
class SlabMergedCurrencyContractTest {

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object get(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    @Test
    void theGateRequiresBothCurrencies() {
        // Timeline passed, frame sequence not yet confirmed past the keyed submission: no free.
        assertFalse(VulkanContext.facet$dedicatedSlabFreeGatePassed(5L, 9L, 7L, 7L));
        // Frame side passed, timeline not yet: no free.
        assertFalse(VulkanContext.facet$dedicatedSlabFreeGatePassed(5L, 4L, 7L, 8L));
        // Neither passed: no free.
        assertFalse(VulkanContext.facet$dedicatedSlabFreeGatePassed(5L, 4L, 7L, 7L));
        // Both passed: free. The frame half is strict (keyed < completed), mirroring the
        // retired-slab drain prefix rule: the submission after the keyed one must also be confirmed.
        assertTrue(VulkanContext.facet$dedicatedSlabFreeGatePassed(5L, 5L, 7L, 8L));
        assertTrue(VulkanContext.facet$dedicatedSlabFreeGatePassed(5L, 9L, 7L, 100L));
    }

    @Test
    void aDedicatedSlabIsFreedOnlyWhenBothCurrenciesPass() throws Exception {
        AtomicLong submitSequence = new AtomicLong(7L);
        AtomicLong completedSequence = new AtomicLong(7L);
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        set(context, "slabReleaseSerial", 100L);
        set(context, "submitSequenceSource", (LongSupplier) submitSequence::get);
        set(context, "completedSequenceSource", (LongSupplier) completedSequence::get);

        SlabAllocator allocator = new SlabAllocator(context, "contract", 0, 64L * 4096, 4, false);

        Class<?> recordClass = Class.forName("org.soutalab.facet.vulkan.hal.SlabAllocator$SlabRecord");
        Constructor<?> recordCtor = recordClass.getDeclaredConstructor(int.class, long.class,
                boolean.class, long.class, long.class);
        recordCtor.setAccessible(true);
        Object record = recordCtor.newInstance(9, 243793920L, true, 0L, 0L);
        @SuppressWarnings("unchecked")
        List<Object> oversizedSlabs = (List<Object>) get(allocator, "oversizedSlabs");
        oversizedSlabs.add(record);

        Constructor<SlabAllocator.SlabAllocation> allocationCtor = SlabAllocator.SlabAllocation.class
                .getDeclaredConstructor(SlabAllocator.class, recordClass,
                        org.soutalab.facet.vulkan.hal.SlabPool.Allocation.class);
        allocationCtor.setAccessible(true);
        SlabAllocator.SlabAllocation allocation = allocationCtor.newInstance(allocator, record, null);

        // Release keyed on timeline value 5, at frame submit sequence 7.
        allocator.release(allocation, 5L);
        assertEquals(1, oversizedSlabs.size());

        // Timeline has passed the key, but the frame scheduler has only confirmed up to the
        // keyed sequence itself: the slab must survive collection (the #1626 fault shape).
        allocator.collectCompleted(9L);
        assertEquals(1, oversizedSlabs.size(),
                "timeline passage alone must not free a dedicated slab");

        // The frame side confirms one past the keyed sequence: both currencies have passed,
        // so the same collection frees the slab.
        completedSequence.set(8L);
        allocator.collectCompleted(9L);
        assertEquals(0, oversizedSlabs.size(),
                "both currencies passed: the dedicated slab is freed");
        assertEquals(0, allocator.oversizedSlabCount());
        assertTrue(new ArrayList<>(((List<?>) get(allocator, "pendingOversized"))).isEmpty());
    }
}
