package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * GL names are unsigned: only framebuffer 0 (the default framebuffer) is a
 * real zero, and a negative name is never issued. The attachment table
 * special-cased texture 0 as detach but stored a negative texture as a live
 * attachment - the forward record, the reverse maps and attachesColor all
 * answered for a name no generation seat handed out - and a negative
 * framebuffer got a record of its own. A negative texture now detaches
 * exactly as texture 0 does, a negative framebuffer stores nothing, and the
 * texture readers refuse a non-positive name the way they already refused 0.
 */
class FramebufferAttachmentNegativeNameContractTest {

    // Names far above the Integer cache and any other test's, so the shared
    // singleton cannot collide with neighbouring tests.
    private static final int FBO_A = 943_001;
    private static final int COLOR_A = 944_001;
    private static final int COLOR_B = 944_002;
    private static final int COLOR_C = 944_003;
    private static final int DEPTH_A = 945_001;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(-FBO_A);
        table.framebufferDeleted(0);
        table.textureDeleted(COLOR_A);
        table.textureDeleted(COLOR_B);
        table.textureDeleted(COLOR_C);
        table.textureDeleted(DEPTH_A);
        table.textureDeleted(-1);
    }

    @Test
    void aNegativeColourTextureDetachesInsteadOfStoring() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, COLOR_A);
        table.attachColor(FBO_A, 3, COLOR_B);
        table.attachColor(FBO_A, 0, -1);
        table.attachColor(FBO_A, 3, -7);
        assertEquals(0, table.colorTexture(FBO_A));
        assertEquals(0, table.colorSlot(FBO_A, 0));
        assertEquals(0, table.colorSlot(FBO_A, 3));
        assertFalse(table.attachesColor(FBO_A, -1));
        assertEquals(0, table.framebufferOfTexture(-1));
        assertEquals(0, table.framebufferForColorTexture(-1));
    }

    @Test
    void aNegativeDepthTextureDetachesInsteadOfStoring() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_A, DEPTH_A);
        table.attachDepth(FBO_A, -1);
        assertEquals(0, table.depthTexture(FBO_A));
        assertEquals(0, table.framebufferOfTexture(-1));
        assertEquals(0, table.framebufferForDepthTexture(-1));
    }

    @Test
    void aNegativeFramebufferStoresNothing() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(-FBO_A, 0, COLOR_C);
        table.attachDepth(-FBO_A, DEPTH_A);
        assertEquals(0, table.colorTexture(-FBO_A));
        assertEquals(0, table.depthTexture(-FBO_A));
        assertFalse(table.attachesColor(-FBO_A, COLOR_C));
        assertEquals(0, table.framebufferForColorTexture(COLOR_C));
        assertEquals(0, table.framebufferForDepthTexture(DEPTH_A));
    }

    @Test
    void framebufferZeroAndPositiveNamesStillAttach() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(0, 0, COLOR_C);
        table.attachColor(FBO_A, 0, COLOR_A);
        table.attachDepth(FBO_A, DEPTH_A);
        assertEquals(COLOR_C, table.colorTexture(0));
        assertEquals(COLOR_A, table.colorTexture(FBO_A));
        assertEquals(DEPTH_A, table.depthTexture(FBO_A));
        assertEquals(FBO_A, table.framebufferForColorTexture(COLOR_A));
        assertEquals(FBO_A, table.framebufferForDepthTexture(DEPTH_A));
    }
}
