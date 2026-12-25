package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Table seat: {@code framebufferDeleted} dropped the reverse texture entry
 * unconditionally, while the attach guards keep it when a texture is shared
 * with another framebuffer. Deleting a sharing framebuffer that the reverse
 * entry does not name therefore erased the entry naming the survivor, so
 * {@code framebufferOfTexture} answered 0 for a texture still attached.
 * These tests pin the guard: only the reverse-named owner's deletion clears
 * the entry, for colour and depth alike.
 */
class FramebufferDeletedSharedReverseContractTest {

    // Names far above the Integer cache and neighbouring tests', so the
    // shared singleton cannot collide with them.
    private static final int FBO_A = 1_204_001;
    private static final int FBO_B = 1_204_002;
    private static final int TEX_COLOR = 1_205_001;
    private static final int TEX_DEPTH = 1_205_002;
    private static final int TEX_SOLO = 1_205_003;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(FBO_B);
        table.textureDeleted(TEX_COLOR);
        table.textureDeleted(TEX_DEPTH);
        table.textureDeleted(TEX_SOLO);
    }

    @Test
    void deletingANonOwnerSharingColourKeepsTheReverseEntry() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, TEX_COLOR);
        table.attachColor(FBO_B, 0, TEX_COLOR);
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_COLOR),
                "the last attach is the reverse entry's owner");
        table.framebufferDeleted(FBO_A);
        assertEquals(TEX_COLOR, table.colorTexture(FBO_B),
                "the survivor still holds the shared colour texture");
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_COLOR),
                "deleting the non-owner must not erase the reverse entry naming the survivor");
    }

    @Test
    void deletingANonOwnerSharingDepthKeepsTheReverseEntry() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_A, TEX_DEPTH);
        table.attachDepth(FBO_B, TEX_DEPTH);
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_DEPTH),
                "the last attach is the reverse entry's owner");
        table.framebufferDeleted(FBO_A);
        assertEquals(TEX_DEPTH, table.depthTexture(FBO_B),
                "the survivor still holds the shared depth texture");
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_DEPTH),
                "deleting the non-owner must not erase the reverse entry naming the survivor");
    }

    @Test
    void deletingTheSoleOwnerStillClearsBothDirections() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, TEX_SOLO);
        table.attachDepth(FBO_A, TEX_DEPTH);
        table.framebufferDeleted(FBO_A);
        assertEquals(0, table.colorTexture(FBO_A));
        assertEquals(0, table.depthTexture(FBO_A));
        assertEquals(0, table.framebufferOfTexture(TEX_SOLO),
                "the sole colour owner's deletion clears the reverse entry");
        assertEquals(0, table.framebufferOfTexture(TEX_DEPTH),
                "the sole depth owner's deletion clears the reverse entry");
    }

    @Test
    void deletingTheReverseOwnerLeavesTheSelfHealingResolution() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_A, TEX_DEPTH);
        table.attachDepth(FBO_B, TEX_DEPTH);
        table.framebufferDeleted(FBO_B);
        assertEquals(FBO_A, table.framebufferForDepthTexture(TEX_DEPTH),
                "the surviving owner still resolves through the forward rescan");
    }
}
