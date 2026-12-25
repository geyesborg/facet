package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Perf seat 67 under #1822: {@code framebufferOfTexture} probed the colour
 * reverse map twice on a hit ({@code containsKey} then {@code get}), the one
 * reader seat 60's single-probe pass left in that shape. Absent reads as the
 * 0 default, so a non-zero answer from one {@code get} is exact and only a 0
 * answer needs the presence check to tell a stored framebuffer 0 (which wins
 * over the depth reverse) from absent (which falls through to it). These
 * tests pin the answers that argument rests on, framebuffer 0 included.
 */
class FramebufferOfTextureSingleProbeContractTest {

    // Names far above the Integer cache and the seat-60 test's, so the shared
    // singleton cannot collide with neighbouring tests.
    private static final int FBO_A = 950_001;
    private static final int FBO_B = 950_002;
    private static final int FBO_C = 950_003;
    private static final int TEX_A = 951_001;
    private static final int TEX_B = 951_002;
    private static final int TEX_C = 951_003;
    private static final int TEX_D = 951_004;
    private static final int TEX_E = 951_005;
    private static final int TEX_F = 951_006;
    private static final int TEX_G = 951_007;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(FBO_B);
        table.framebufferDeleted(FBO_C);
        table.framebufferDeleted(0);
        for (int texture : new int[] {TEX_A, TEX_B, TEX_C, TEX_D, TEX_E, TEX_F, TEX_G}) {
            table.textureDeleted(texture);
        }
    }

    @Test
    void colourHitWinsOverDepthAndDepthAnswersAlone() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_B, TEX_A);
        table.attachColor(FBO_A, 0, TEX_A);
        table.attachDepth(FBO_B, TEX_B);

        assertEquals(FBO_A, table.framebufferOfTexture(TEX_A),
                "a non-zero colour reverse wins over the depth reverse");
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_B),
                "no colour reverse falls through to the depth reverse");
        assertEquals(0, table.framebufferOfTexture(TEX_E),
                "absent from both reverses answers 0");
    }

    @Test
    void storedColourZeroWinsOverDepthUntilDropped() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_C, TEX_C);
        table.attachColor(0, 0, TEX_C);

        assertEquals(0, table.framebufferOfTexture(TEX_C),
                "a stored colour reverse of 0 wins over the depth reverse");

        // Framebuffer 0 re-attaching drops the reverse it owns, so the depth
        // reverse answers again -- only if stored 0 was told from absent.
        table.attachColor(0, 0, TEX_D);
        assertEquals(FBO_C, table.framebufferOfTexture(TEX_C));
        assertEquals(0, table.framebufferOfTexture(TEX_D),
                "the new stored colour reverse of 0 answers 0, not a depth fall-through");
    }

    @Test
    void droppedColourReverseFallsThroughToDepth() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_B, TEX_F);
        table.attachColor(FBO_A, 0, TEX_F);
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_F));

        // The colour owner moving on drops its reverse; depth answers again.
        table.attachColor(FBO_A, 0, TEX_G);
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_F));
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_G));

        table.textureDeleted(TEX_F);
        assertEquals(0, table.framebufferOfTexture(TEX_F),
                "a deleted texture answers 0 from both reverses");
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_G),
                "neighbouring records survive");
    }
}
