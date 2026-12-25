package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A texture can be framebuffer 0's slot-0 colour attachment while another
 * framebuffer records it at an MRT slot (1..7). Framebuffer 0 is a stored
 * owner, not "not found": {@code framebufferForColorTexture} resolves slot 0
 * before the MRT slots, so a stored reverse naming 0 -- or a repair scan
 * that finds 0 -- must not fall through to the MRT scan, which would answer
 * the MRT framebuffer and overwrite the reverse entry with it.
 */
class FramebufferAttachmentZeroOwnerMrtContractTest {

    // Names far above the Integer cache and any neighbouring test's, so the
    // shared singleton cannot collide with them.
    private static final int FBO_A = 950_001;
    private static final int FBO_B = 950_002;
    private static final int FBO_C = 950_003;
    private static final int COLOR_A = 951_001;
    private static final int COLOR_B = 951_002;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_A);
        table.framebufferDeleted(FBO_B);
        table.framebufferDeleted(FBO_C);
        table.framebufferDeleted(0);
        table.textureDeleted(COLOR_A);
        table.textureDeleted(COLOR_B);
    }

    @Test
    void storedReverseZeroBeatsAnMrtSlotSharingTheTexture() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_B, 1, COLOR_A);
        table.attachColor(0, 0, COLOR_A);

        assertEquals(0, table.framebufferForColorTexture(COLOR_A),
                "the stored slot-0 owner 0 wins over the MRT slot");
        assertEquals(0, table.framebufferOfTexture(COLOR_A),
                "the resolution must not overwrite the reverse entry with the MRT owner");
    }

    @Test
    void repairScanFindingFramebufferZeroBeatsAnMrtSlotSharingTheTexture() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_B, 1, COLOR_A);
        table.attachColor(0, 0, COLOR_A);
        // FBO_C takes the reverse, then moves on and drops it, leaving the
        // forward records (slot 0 of framebuffer 0, MRT slot of FBO_B) for
        // the self-healing scan to repair from.
        table.attachColor(FBO_C, 0, COLOR_A);
        table.attachColor(FBO_C, 0, COLOR_B);

        assertEquals(0, table.framebufferForColorTexture(COLOR_A),
                "the slot-0 repair scan finds framebuffer 0 before the MRT scan");
        assertEquals(0, table.framebufferOfTexture(COLOR_A),
                "the repaired reverse names framebuffer 0, not the MRT owner");
    }

    @Test
    void mrtOnlySharingStillResolvesToTheMrtOwner() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_B, 1, COLOR_A);

        assertEquals(FBO_B, table.framebufferForColorTexture(COLOR_A));
        assertEquals(FBO_B, table.framebufferOfTexture(COLOR_A));
    }

    @Test
    void nonZeroSlotZeroOwnerStillBeatsAnMrtSlotSharingTheTexture() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_B, 1, COLOR_A);
        table.attachColor(FBO_A, 0, COLOR_A);

        assertEquals(FBO_A, table.framebufferForColorTexture(COLOR_A));
        assertEquals(FBO_A, table.framebufferOfTexture(COLOR_A));
    }
}
