package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

/**
 * The H3 handle-carrying retirement record (NEON-FINALFORM 問4-H3): the
 * compiled pack graph retires its variant pool only when a retirement
 * names a view a live variant references, so retirements record their
 * handle, and the executor drains them under a watermark that never
 * advances past a record the drain did not observe. The record lives on
 * the context beside the coarse retire generation; these tests exercise
 * it on a bare context, whose retire fields need no device.
 */
class VulkanContextRetireRecordTest {

    private static VulkanContext bareContext() throws Exception {
        Constructor<VulkanContext> ctor = VulkanContext.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    @Test
    void handledRetirementsDrainByHandle() throws Exception {
        VulkanContext context = bareContext();
        context.noteImageViewRetired(111L);
        context.noteImageViewRetired(222L);
        VulkanContext.RetiredViews drained = context.drainRetiredViews(0L);
        long[] handles = drained.handles().clone();
        Arrays.sort(handles);
        assertArrayEquals(new long[]{111L, 222L}, handles);
        assertFalse(drained.unattributed());
        assertTrue(drained.watermark() > 0L);
        VulkanContext.RetiredViews again = context.drainRetiredViews(drained.watermark());
        assertEquals(0, again.handles().length, "drained records stay drained");
        assertEquals(drained.watermark(), again.watermark());
    }

    @Test
    void unattributedRetirementsDegradeTheDrain() throws Exception {
        VulkanContext context = bareContext();
        context.noteImageViewRetired();
        VulkanContext.RetiredViews drained = context.drainRetiredViews(0L);
        assertTrue(drained.unattributed(),
                "a retirement without a handle reports as unattributed");
        assertEquals(0, drained.handles().length);
        context.noteImageViewRetired(0L);
        VulkanContext.RetiredViews zero = context.drainRetiredViews(drained.watermark());
        assertTrue(zero.unattributed(), "a zero handle degrades to the unattributed form");
    }

    @Test
    void intoFormReusesTheTargetAndNeverLeaksStaleHandles() throws Exception {
        VulkanContext context = bareContext();
        VulkanContext.RetiredViewsDrain drain = new VulkanContext.RetiredViewsDrain();
        for (long handle = 1L; handle <= 20L; handle++) {
            context.noteImageViewRetired(handle);
        }
        context.drainRetiredViewsInto(drain, 0L);
        assertEquals(20, drain.count(), "the scratch grows past its initial capacity");
        long watermark = drain.watermark();
        assertTrue(watermark > 0L);
        context.noteImageViewRetired(999L);
        context.drainRetiredViewsInto(drain, watermark);
        assertEquals(1, drain.count(), "a later drain resets the count, so no stale handle is read");
        assertEquals(999L, drain.handleAt(0));
        assertFalse(drain.unattributed());
        long secondWatermark = drain.watermark();
        assertTrue(secondWatermark > watermark);
        context.drainRetiredViewsInto(drain, secondWatermark);
        assertEquals(0, drain.count());
        assertEquals(secondWatermark, drain.watermark(), "an empty drain keeps the watermark");
    }

    @Test
    void intoFormMatchesTheRecordForm() throws Exception {
        VulkanContext context = bareContext();
        context.noteImageViewRetired(111L);
        context.noteImageViewRetired();
        VulkanContext.RetiredViewsDrain drain = new VulkanContext.RetiredViewsDrain();
        context.drainRetiredViewsInto(drain, 0L);
        assertEquals(1, drain.count());
        assertEquals(111L, drain.handleAt(0));
        assertTrue(drain.unattributed());
        assertTrue(drain.watermark() > 0L);
    }

    @Test
    void recordsStayBoundedWhenNoDrainerRuns() throws Exception {
        VulkanContext context = bareContext();
        // No pack executor drains while shaders are off, so retirements
        // recorded in that mode must not accumulate without bound: past
        // the record cap the window degrades to unattributed instead.
        for (long handle = 1L; handle <= 5000L; handle++) {
            context.noteImageViewRetired(handle);
        }
        VulkanContext.RetiredViews drained = context.drainRetiredViews(0L);
        assertTrue(drained.unattributed(),
                "overflow degrades the window to the conservative unattributed form");
        assertTrue(drained.handles().length <= 4096,
                "the record map stays bounded without a drainer, got " + drained.handles().length);
        assertTrue(drained.watermark() > 0L);
    }

    @Test
    void watermarkNeverSkipsAnUnseenRecord() throws Exception {
        VulkanContext context = bareContext();
        context.noteImageViewRetired(111L);
        VulkanContext.RetiredViews first = context.drainRetiredViews(0L);
        context.noteImageViewRetired(333L);
        VulkanContext.RetiredViews second = context.drainRetiredViews(first.watermark());
        assertArrayEquals(new long[]{333L}, second.handles(),
                "a record landing after a drain arrives in the next one, never skipped");
        assertTrue(second.watermark() > first.watermark());
    }
}
