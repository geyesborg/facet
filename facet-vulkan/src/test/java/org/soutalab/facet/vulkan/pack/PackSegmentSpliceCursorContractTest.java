package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.soutalab.facet.vulkan.TestInstances;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contract for the #1822 worker-owned splice cursor: one
 * {@link PackSegmentSpliceCursor} serves every recorded pack frame of
 * {@code PackRenderWorker.VulkanPrimaryBatchBackend} instead of per-frame holder
 * arrays plus a capturing lambda. Executes the production cursor with dummy
 * command buffers and a recording {@code SegmentOps}; no device is used.
 * Pins: beginFrame resets index/active, a splice ends the current segment,
 * appends the pair to the frame's builder in order, begins and activates the
 * next segment; exhaustion and a null cached primary are side-effect-free
 * nulls; rebinding to a new frame leaks no state from the previous frame.
 */
class PackSegmentSpliceCursorContractTest {

    private static VkCommandBuffer dummy(long handle) throws Exception {
        VkDevice device = TestInstances.allocate(VkDevice.class);
        return new VkCommandBuffer(handle, device);
    }

    private static final class RecordingOps implements PackSegmentSpliceCursor.SegmentOps {
        final List<String> events = new ArrayList<>();

        @Override
        public void endPrimary(VkCommandBuffer cmd) {
            events.add("end:" + cmd.address());
        }

        @Override
        public void beginPrimary(VkCommandBuffer cmd) {
            events.add("begin:" + cmd.address());
        }
    }

    @Test
    void spliceEndsAppendsBeginsAndActivatesNextSegment() throws Exception {
        RecordingOps ops = new RecordingOps();
        PackSegmentSpliceCursor cursor = new PackSegmentSpliceCursor(ops);
        VkCommandBuffer seg0 = dummy(10L);
        VkCommandBuffer seg1 = dummy(11L);
        VkCommandBuffer seg2 = dummy(12L);
        VkCommandBuffer cached = dummy(99L);
        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(5L, 0);

        cursor.beginFrame(new VkCommandBuffer[]{seg0, seg1, seg2}, builder);
        assertSame(seg0, cursor.active());

        VkCommandBuffer next = cursor.spliceExternalPrimary(seg0, cached);

        assertSame(seg1, next);
        assertSame(seg1, cursor.active());
        assertEquals(List.of("end:10", "begin:11"), ops.events);
        PackCommandBatch batch = builder.build();
        assertEquals(List.of(seg0, cached), batch.primaryBuffers());
    }

    @Test
    void exhaustionAndNullCachedPrimaryAreSideEffectFree() throws Exception {
        RecordingOps ops = new RecordingOps();
        PackSegmentSpliceCursor cursor = new PackSegmentSpliceCursor(ops);
        VkCommandBuffer seg0 = dummy(20L);
        VkCommandBuffer seg1 = dummy(21L);
        VkCommandBuffer cached = dummy(98L);
        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(6L, 0);
        cursor.beginFrame(new VkCommandBuffer[]{seg0, seg1}, builder);

        assertNull(cursor.spliceExternalPrimary(seg0, null));
        assertSame(seg1, cursor.spliceExternalPrimary(seg0, cached));
        // Only one auxiliary segment exists; the next splice must refuse cleanly.
        assertNull(cursor.spliceExternalPrimary(seg1, cached));

        assertEquals(List.of("end:20", "begin:21"), ops.events);
        assertSame(seg1, cursor.active());
        assertEquals(1, builder.build().spliceCount());
    }

    @Test
    void beginFrameRebindsWithoutLeakingPreviousFrameState() throws Exception {
        RecordingOps ops = new RecordingOps();
        PackSegmentSpliceCursor cursor = new PackSegmentSpliceCursor(ops);
        VkCommandBuffer a0 = dummy(30L);
        VkCommandBuffer a1 = dummy(31L);
        VkCommandBuffer b0 = dummy(40L);
        VkCommandBuffer b1 = dummy(41L);
        VkCommandBuffer cached = dummy(97L);

        PackCommandBatch.Builder firstBuilder = new PackCommandBatch.Builder(7L, 0);
        cursor.beginFrame(new VkCommandBuffer[]{a0, a1}, firstBuilder);
        assertSame(a1, cursor.spliceExternalPrimary(a0, cached));

        PackCommandBatch.Builder secondBuilder = new PackCommandBatch.Builder(8L, 1);
        cursor.beginFrame(new VkCommandBuffer[]{b0, b1}, secondBuilder);
        assertSame(b0, cursor.active());
        assertSame(b1, cursor.spliceExternalPrimary(b0, cached));

        // The second frame's splice went to the second builder only.
        assertEquals(List.of(b0, cached), secondBuilder.build().primaryBuffers());
        assertEquals(List.of(a0, cached), firstBuilder.build().primaryBuffers());
        assertEquals(
                List.of("end:30", "begin:31", "end:40", "begin:41"), ops.events);
    }
}
