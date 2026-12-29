package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Table seat: when the framebuffer a shared texture's reverse entry names
 * moved on — re-attached, detached, or was deleted — the entry was erased
 * even though another framebuffer still attached the texture, so the
 * single-probe {@code framebufferOfTexture} answered 0 (or fell through to
 * the depth reverse) for a live attachment; only the self-healing
 * resolutions repaired it. An MRT-only texture the healing resolution had
 * named was likewise left naming its old framebuffer after a slot detach
 * or deletion. These tests pin the writer-side repair: the entry is
 * re-pointed at a surviving owner (slot 0 first, then MRT slots), kept
 * while this framebuffer still attaches the texture at another slot, and
 * dropped only when no owner survives.
 */
class FramebufferSharedReverseSurvivorContractTest {

    // Names far above the Integer cache and neighbouring tests', so the
    // shared singleton cannot collide with them.
    private static final int FBO_A = 1_304_001;
    private static final int FBO_B = 1_304_002;
    private static final int FBO_C = 1_304_003;
    private static final int TEX_COLOR = 1_305_001;
    private static final int TEX_DEPTH = 1_305_002;
    private static final int TEX_OTHER = 1_305_003;
    private static final int TEX_SOLO = 1_305_004;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(FBO_B);
        table.framebufferDeleted(FBO_C);
        table.framebufferDeleted(0);
        table.textureDeleted(TEX_COLOR);
        table.textureDeleted(TEX_DEPTH);
        table.textureDeleted(TEX_OTHER);
        table.textureDeleted(TEX_SOLO);
    }

    @Test
    void colourOwnerDetachingRepointsAtTheSurvivor() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, TEX_COLOR);
        table.attachColor(FBO_B, 0, TEX_COLOR);
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_COLOR),
                "the last attach is the reverse entry's owner");
        table.attachColor(FBO_B, 0, 0);
        assertEquals(TEX_COLOR, table.colorTexture(FBO_A),
                "the survivor still holds the shared colour texture");
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_COLOR),
                "the reverse entry re-points at the survivor, not erased");
    }

    @Test
    void depthOwnerReattachingRepointsAtTheSurvivor() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_A, TEX_DEPTH);
        table.attachDepth(FBO_B, TEX_DEPTH);
        table.attachDepth(FBO_B, TEX_OTHER);
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_DEPTH),
                "the shared depth reverse re-points at the survivor");
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_OTHER));
    }

    @Test
    void deletingTheReverseOwnerRepointsColourAndDepth() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, TEX_COLOR);
        table.attachColor(FBO_B, 0, TEX_COLOR);
        table.attachDepth(FBO_A, TEX_DEPTH);
        table.attachDepth(FBO_B, TEX_DEPTH);
        table.framebufferDeleted(FBO_B);
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_COLOR),
                "the colour survivor resolves without the healing scan");
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_DEPTH),
                "the depth survivor resolves without the healing scan");
    }

    @Test
    void mrtSurvivorAndFramebufferZeroSurvivorAreRepointed() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 2, TEX_COLOR);
        table.attachColor(FBO_B, 0, TEX_COLOR);
        table.framebufferDeleted(FBO_B);
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_COLOR),
                "an MRT-only survivor is found after the slot-0 scan");

        table.attachDepth(FBO_C, TEX_SOLO);
        table.attachColor(0, 0, TEX_SOLO);
        table.attachColor(FBO_B, 0, TEX_SOLO);
        table.attachColor(FBO_B, 0, TEX_OTHER);
        assertEquals(0, table.framebufferOfTexture(TEX_SOLO),
                "framebuffer 0 is the surviving colour owner, so its stored "
                        + "0 wins over the depth reverse instead of falling through");
    }

    @Test
    void mrtDetachAndDeleteDoNotLeaveAStaleReverse() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 2, TEX_COLOR);
        assertEquals(FBO_A, table.framebufferForColorTexture(TEX_COLOR),
                "the healing resolution names the MRT owner");
        table.attachColor(FBO_A, 2, 0);
        assertEquals(0, table.framebufferOfTexture(TEX_COLOR),
                "detaching the MRT slot drops the reverse it owned");

        table.attachColor(FBO_A, 3, TEX_COLOR);
        assertEquals(FBO_A, table.framebufferForColorTexture(TEX_COLOR));
        table.framebufferDeleted(FBO_A);
        assertEquals(0, table.framebufferOfTexture(TEX_COLOR),
                "deleting an MRT-only owner drops the reverse it owned");
    }

    @Test
    void stillAttachedAtAnotherSlotKeepsTheReverse() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_A, 0, TEX_COLOR);
        table.attachColor(FBO_A, 2, TEX_COLOR);
        table.attachColor(FBO_A, 0, TEX_OTHER);
        assertEquals(FBO_A, table.framebufferOfTexture(TEX_COLOR),
                "the texture is still attached here at slot 2");
        table.attachColor(FBO_A, 2, 0);
        assertEquals(0, table.framebufferOfTexture(TEX_COLOR),
                "once no slot attaches it, the reverse is dropped");
    }

    @Test
    void soleOwnerLeavingStillClearsAndDepthAnswersAgain() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachDepth(FBO_B, TEX_SOLO);
        table.attachColor(FBO_A, 0, TEX_SOLO);
        table.attachColor(FBO_A, 0, TEX_OTHER);
        assertEquals(FBO_B, table.framebufferOfTexture(TEX_SOLO),
                "no colour survivor: the colour reverse is dropped and depth answers");
        table.attachDepth(FBO_B, 0);
        assertEquals(0, table.framebufferOfTexture(TEX_SOLO),
                "no depth survivor either: both reverses are gone");
    }
}
