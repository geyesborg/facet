package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for q-facet-v040-1360, the last same-shape seat from the
 * MemoryStack batch-accumulation sweep (q-facet-v040-1333):
 * {@code PackAttachments.flushBarriers} must not calloc the whole uncapped
 * pending-barrier set into one stack frame. The slice planner is pinned by
 * execution; the per-slice frame shape of {@code flushBarriers} itself is
 * pinned by source shape, because recording needs a live command buffer —
 * the same treatment {@code MemoryStackBatchAccumulationTest} gives the
 * per-item frames it covers.
 */
class PackBarrierStackSliceTest {

    @Test
    void barrierSlicesBoundEachStackFrame() {
        assertEquals(0, PackAttachments.barrierSliceEnd(0, 0));
        assertEquals(1, PackAttachments.barrierSliceEnd(0, 1));
        assertEquals(PackAttachments.BARRIER_SLICE,
                PackAttachments.barrierSliceEnd(0, PackAttachments.BARRIER_SLICE));
        assertEquals(PackAttachments.BARRIER_SLICE,
                PackAttachments.barrierSliceEnd(0, PackAttachments.BARRIER_SLICE + 1));

        // Walking the planner covers an arbitrarily large pending set in
        // bounded slices and always progresses.
        int count = 5000;
        int from = 0;
        int slices = 0;
        while (from < count) {
            int to = PackAttachments.barrierSliceEnd(from, count);
            assertTrue(to > from, "slice planner must progress");
            assertTrue(to - from <= PackAttachments.BARRIER_SLICE,
                    "slice stays inside the frame bound");
            from = to;
            slices++;
        }
        assertEquals(count, from);
        assertEquals((count + PackAttachments.BARRIER_SLICE - 1) / PackAttachments.BARRIER_SLICE,
                slices);
    }

    @Test
    void flushBarriersRecordsPerSliceUnderFreshStackFrames() throws IOException {
        String source = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/"
                + "PackAttachments.java");
        int start = source.indexOf("void flushBarriers(VkCommandBuffer cmd)");
        assertTrue(start >= 0, "missing flushBarriers");
        int end = source.indexOf("private long resizeGeneration;", start);
        assertTrue(end > start, "missing method after flushBarriers");
        String body = source.substring(start, end);

        assertFalse(body.contains("VkImageMemoryBarrier2.calloc(pendingBarrierCount"),
                "the whole pending set must not be calloc-ed into one frame");
        int loop = body.indexOf("do {");
        int push = body.indexOf("try (MemoryStack stack = MemoryStack.stackPush())");
        int calloc = body.indexOf("VkImageMemoryBarrier2.calloc(to - from, stack)");
        int record = body.indexOf("vkCmdPipelineBarrier2(cmd, dependency)");
        assertTrue(loop >= 0 && push > loop && calloc > push && record > calloc,
                "each slice opens its own stack frame, callocs only the slice, and records");
        assertTrue(body.contains("memoryPending = false;"),
                "the accumulated memory barrier rides only the first slice");
    }

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        Path file = Files.exists(direct) ? direct : Paths.get("..").resolve(repoRelative);
        return Files.readString(file).replace("\r\n", "\n");
    }
}
