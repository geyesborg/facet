package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The attachment table's readers run on draw-submit and texture-supply paths keyed by GL
 * names, which pass the {@code Integer} cache almost immediately: the boxed maps these
 * replaced allocated a key object per lookup (~43 bytes per colour+depth+slot reader
 * triple at names above the cache, probe on JDK 25). The primitive maps must answer the
 * same records — shared textures, the re-attach guard, delete sweeps — without allocating
 * on the reader path.
 */
class FramebufferAttachmentAllocationTest {

    // Names far above the Integer cache and any other test's, so boxing cannot hide and
    // the shared singleton cannot collide with neighbouring tests.
    private static final int FBO_A = 910_001;
    private static final int FBO_B = 910_002;
    private static final int COLOR_A = 920_001;
    private static final int COLOR_B = 920_002;
    private static final int COLOR_SLOT = 920_003;
    private static final int DEPTH = 930_001;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(FBO_B);
    }

    @Test
    void readersAnswerTheSameRecordsAtHighNames() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, COLOR_A);
        table.attachColor(FBO_A, 2, COLOR_SLOT);
        table.attachDepth(FBO_A, DEPTH);
        // A second framebuffer shares the depth texture and takes over the colour reverse.
        table.attachColor(FBO_B, 0, COLOR_A);
        table.attachDepth(FBO_B, DEPTH);

        assertEquals(COLOR_A, table.colorTexture(FBO_A));
        assertEquals(COLOR_A, table.colorTexture(FBO_B));
        assertEquals(COLOR_SLOT, table.colorSlot(FBO_A, 2));
        assertEquals(0, table.colorSlot(FBO_A, 1));
        assertEquals(0, table.colorSlot(FBO_A, FramebufferAttachmentTable.COLOR_SLOTS));
        assertEquals(DEPTH, table.depthTexture(FBO_A));
        assertEquals(DEPTH, table.depthTexture(FBO_B));
        assertEquals(FBO_B, table.framebufferOfTexture(COLOR_A), "colour reverse names the last attach");
        assertEquals(FBO_B, table.framebufferOfTexture(DEPTH), "depth reverse names the last attach");
        assertEquals(0, table.framebufferOfTexture(999_999));
        assertTrue(table.attachesColor(FBO_A, COLOR_SLOT));
        assertFalse(table.attachesColor(FBO_B, COLOR_SLOT));
        assertEquals(2, table.framebuffersWithColorTexture(COLOR_A).size());

        // Re-attaching FBO_A must not drop the reverse entry FBO_B owns (the shared guard).
        table.attachColor(FBO_A, 0, COLOR_B);
        assertEquals(FBO_B, table.framebufferOfTexture(COLOR_A));
        assertEquals(FBO_A, table.framebufferOfTexture(COLOR_B));

        // Detaching the depth owner leaves the shared record resolvable through the scan.
        table.attachDepth(FBO_B, 0);
        assertEquals(0, table.depthTexture(FBO_B));
        assertEquals(FBO_A, table.framebufferForDepthTexture(DEPTH));

        // Deleting a slot-0 texture clears both directions.
        table.textureDeleted(COLOR_B);
        assertEquals(0, table.colorTexture(FBO_A));
        assertEquals(0, table.framebufferOfTexture(COLOR_B));
    }

    @Test
    void readersDoNotAllocateAtHighNames() {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, COLOR_A);
        table.attachColor(FBO_A, 1, COLOR_SLOT);
        table.attachDepth(FBO_A, DEPTH);
        int[] out = new int[FramebufferAttachmentTable.COLOR_SLOTS];
        long sum = 0;
        int rounds = 100_000;
        for (int i = 0; i < rounds; i++) {
            sum += table.colorTexture(FBO_A) + table.depthTexture(FBO_A) + table.colorSlot(FBO_A, 1)
                    + table.framebufferOfTexture(COLOR_A) + table.framebufferForColorTexture(COLOR_A)
                    + table.framebufferForDepthTexture(DEPTH);
            table.colorAttachments(FBO_A, out);
            sum += out[0] + out[1];
        }
        long thread = Thread.currentThread().threadId();
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int i = 0; i < rounds; i++) {
            sum += table.colorTexture(FBO_A) + table.depthTexture(FBO_A) + table.colorSlot(FBO_A, 1)
                    + table.framebufferOfTexture(COLOR_A) + table.framebufferForColorTexture(COLOR_A)
                    + table.framebufferForDepthTexture(DEPTH);
            table.colorAttachments(FBO_A, out);
            sum += out[0] + out[1];
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;
        long expectedPerRound = (long) COLOR_A + DEPTH + COLOR_SLOT + FBO_A + FBO_A + FBO_A + COLOR_A + COLOR_SLOT;
        assertEquals(expectedPerRound * rounds * 2, sum, "every reader answered the filed record, every round");
        assertTrue(allocated < 64 * 1024,
                "reader path allocated " + allocated + " bytes over " + rounds + " rounds");
    }
}
