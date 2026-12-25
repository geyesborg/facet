package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Table seat: {@code textureDeleted} cleared only the one framebuffer the
 * reverse map names. The reverse entry holds just the last framebuffer a
 * texture was attached to, and a colour texture attached only at slots
 * 1..7 has no reverse entry at all, so a deleted texture stayed recorded
 * on every other sharing framebuffer (and in those MRT slots) - and the
 * self-healing {@code framebufferForColorTexture} /
 * {@code framebufferForDepthTexture} resolutions then resurrected the
 * reverse entry for a texture that no longer exists. The method's own
 * contract is that a deleted texture stops being <em>any</em>
 * framebuffer's attachment; these tests pin that for shared colour,
 * MRT-only colour and shared depth, with a sole-owner pin.
 */
class FramebufferTextureDeletedSharedContractTest {

    // Names far above the Integer cache and neighbouring tests', so the
    // shared singleton cannot collide with them.
    private static final int FBO_A = 1_214_001;
    private static final int FBO_B = 1_214_002;
    private static final int TEX_COLOR = 1_215_001;
    private static final int TEX_DEPTH = 1_215_002;
    private static final int TEX_OTHER = 1_215_003;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(FBO_B);
        table.textureDeleted(TEX_COLOR);
        table.textureDeleted(TEX_DEPTH);
        table.textureDeleted(TEX_OTHER);
    }

    @Test
    void deletingASharedColourTextureClearsEveryFramebuffer() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, TEX_COLOR);
        table.attachColor(FBO_B, 0, TEX_COLOR);
        table.textureDeleted(TEX_COLOR);
        assertEquals(0, table.colorTexture(FBO_A),
                "the non-reverse-owner must not keep a deleted colour texture");
        assertEquals(0, table.colorTexture(FBO_B));
        assertFalse(table.attachesColor(FBO_A, TEX_COLOR));
        assertEquals(0, table.framebufferOfTexture(TEX_COLOR));
        assertEquals(0, table.framebufferForColorTexture(TEX_COLOR),
                "the self-healing resolution must not resurrect a deleted texture");
    }

    @Test
    void deletingAnMrtOnlyColourTextureClearsItsSlot() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        // No slot-0 attach, so no reverse entry exists for this texture;
        // deliberately no resolution before the delete either.
        table.attachColor(FBO_A, 1, TEX_COLOR);
        table.textureDeleted(TEX_COLOR);
        assertEquals(0, table.colorSlot(FBO_A, 1),
                "a deleted MRT-only texture must leave its slot");
        assertFalse(table.attachesColor(FBO_A, TEX_COLOR));
        assertEquals(0, table.framebufferForColorTexture(TEX_COLOR),
                "the slot scan must not resurrect a deleted texture");
    }

    @Test
    void deletingASharedDepthTextureClearsEveryFramebuffer() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_A, TEX_DEPTH);
        table.attachDepth(FBO_B, TEX_DEPTH);
        table.textureDeleted(TEX_DEPTH);
        assertEquals(0, table.depthTexture(FBO_A),
                "the non-reverse-owner must not keep a deleted depth texture");
        assertEquals(0, table.depthTexture(FBO_B));
        assertEquals(0, table.framebufferOfTexture(TEX_DEPTH));
        assertEquals(0, table.framebufferForDepthTexture(TEX_DEPTH),
                "the self-healing resolution must not resurrect a deleted texture");
    }

    @Test
    void deletingOneTextureLeavesOtherAttachmentsAlone() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, TEX_COLOR);
        table.attachColor(FBO_B, 0, TEX_OTHER);
        table.attachDepth(FBO_B, TEX_DEPTH);
        table.textureDeleted(TEX_COLOR);
        assertEquals(0, table.colorTexture(FBO_A), "the sole owner still clears");
        assertEquals(TEX_OTHER, table.colorTexture(FBO_B),
                "another framebuffer's colour texture is untouched");
        assertEquals(TEX_DEPTH, table.depthTexture(FBO_B),
                "another texture's depth record is untouched");
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_OTHER));
    }
}
