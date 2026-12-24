package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Perf seat 60 under #1822: the attachment table's reverse-map guards and
 * self-healing resolutions probed twice on a hit ({@code containsKey} then
 * {@code get}), and {@code framebufferDeleted} probed then removed. Absent
 * reads as the 0 default, so a non-zero answer from one {@code get} is exact
 * and only a 0 answer needs the presence check to tell a stored framebuffer 0
 * from absent; the forward maps only store non-zero textures, so
 * {@code remove} answering 0 is exactly "no record". These tests pin the
 * answers that argument rests on, framebuffer 0 included.
 */
class FramebufferAttachmentSingleProbeContractTest {

    // Names far above the Integer cache and any other test's, so the shared
    // singleton cannot collide with neighbouring tests.
    private static final int FBO_A = 940_001;
    private static final int FBO_B = 940_002;
    private static final int FBO_C = 940_003;
    private static final int COLOR_A = 941_001;
    private static final int COLOR_B = 941_002;
    private static final int COLOR_C = 941_003;
    private static final int DEPTH_A = 942_001;
    private static final int DEPTH_B = 942_002;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(FBO_B);
        table.framebufferDeleted(FBO_C);
        table.framebufferDeleted(0);
        table.textureDeleted(COLOR_A);
        table.textureDeleted(COLOR_B);
        table.textureDeleted(COLOR_C);
        table.textureDeleted(DEPTH_A);
        table.textureDeleted(DEPTH_B);
    }

    @Test
    void sharedReverseSurvivesReattachAndOwnedReverseIsDropped() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, COLOR_A);
        table.attachColor(FBO_B, 0, COLOR_A);
        table.attachDepth(FBO_A, DEPTH_A);
        table.attachDepth(FBO_B, DEPTH_A);

        // The reverse entries name FBO_B, so FBO_A re-attaching keeps them.
        table.attachColor(FBO_A, 0, COLOR_B);
        table.attachDepth(FBO_A, DEPTH_B);
        assertEquals(FBO_B, table.framebufferOfTexture(COLOR_A));
        assertEquals(FBO_B, table.framebufferOfTexture(DEPTH_A));
        assertEquals(FBO_A, table.framebufferOfTexture(COLOR_B));
        assertEquals(FBO_A, table.framebufferOfTexture(DEPTH_B));

        // The owner re-attaching drops its own reverse entry.
        table.attachColor(FBO_B, 0, COLOR_C);
        assertEquals(0, table.framebufferOfTexture(COLOR_A));
        assertEquals(FBO_B, table.framebufferOfTexture(COLOR_C));
    }

    @Test
    void framebufferZeroReverseIsStoredNotAbsent() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        // Depth reverse names FBO_C; colour reverse then names framebuffer 0.
        table.attachDepth(FBO_C, COLOR_A);
        table.attachColor(0, 0, COLOR_A);
        assertEquals(0, table.framebufferOfTexture(COLOR_A),
                "a stored colour reverse of 0 wins over the depth reverse");
        assertEquals(0, table.framebufferForColorTexture(COLOR_A));

        // Re-attaching framebuffer 0 drops the reverse it owns, so the depth
        // reverse answers again -- only if stored 0 was told from absent.
        table.attachColor(0, 0, COLOR_B);
        assertEquals(FBO_C, table.framebufferOfTexture(COLOR_A));
        assertEquals(0, table.framebufferOfTexture(COLOR_B));

        // The depth twin: stored 0 resolves as 0, not by scanning to FBO_C,
        // which also records the same depth texture.
        table.attachDepth(FBO_C, DEPTH_A);
        table.attachDepth(0, DEPTH_A);
        assertEquals(0, table.framebufferForDepthTexture(DEPTH_A));
        table.attachDepth(0, DEPTH_B);
        assertEquals(FBO_C, table.framebufferForDepthTexture(DEPTH_A),
                "dropping framebuffer 0's reverse lets the scan repair to FBO_C");
    }

    @Test
    void framebufferDeletedClearsBothDirectionsAndAbsentIsNoOp() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, COLOR_A);
        table.attachDepth(FBO_A, DEPTH_A);
        table.attachColor(FBO_B, 0, COLOR_B);

        table.framebufferDeleted(FBO_C);
        assertEquals(COLOR_A, table.colorTexture(FBO_A), "deleting an absent framebuffer changes nothing");
        assertEquals(FBO_B, table.framebufferOfTexture(COLOR_B));

        table.framebufferDeleted(FBO_A);
        assertEquals(0, table.colorTexture(FBO_A));
        assertEquals(0, table.depthTexture(FBO_A));
        assertEquals(0, table.framebufferOfTexture(COLOR_A));
        assertEquals(0, table.framebufferOfTexture(DEPTH_A));
        assertEquals(FBO_B, table.framebufferOfTexture(COLOR_B), "neighbouring records survive");
    }

    @Test
    void staleReverseIsRepairedByScan() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, COLOR_A);
        table.attachColor(FBO_B, 0, COLOR_A);
        // FBO_B moving on drops the reverse; FBO_A's forward record remains.
        table.attachColor(FBO_B, 0, COLOR_B);
        assertEquals(FBO_A, table.framebufferForColorTexture(COLOR_A));
        assertEquals(FBO_A, table.framebufferOfTexture(COLOR_A), "the scan repaired the reverse");

        table.attachDepth(FBO_A, DEPTH_A);
        table.attachDepth(FBO_B, DEPTH_A);
        table.attachDepth(FBO_B, DEPTH_B);
        assertEquals(FBO_A, table.framebufferForDepthTexture(DEPTH_A));
        assertEquals(FBO_A, table.framebufferOfTexture(DEPTH_A));
    }
}
