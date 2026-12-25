package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 0 is the GL "no name" value and the attachment table never stores it as a
 * texture, but an absent record and an empty colour slot both read as 0.
 * {@code attachesColor} compared the probe straight against those reads, so
 * every framebuffer - recorded or not - answered that it attaches texture 0,
 * where the self-healing resolutions ({@code framebufferForColorTexture},
 * {@code framebufferForDepthTexture}) already refuse 0 outright. A caller
 * probing a detached or never-attached name must get "not attached", not a
 * match against the empty seats.
 */
class FramebufferAttachesColorZeroContractTest {

    // Names no neighbouring test files, so the shared singleton cannot collide.
    private static final int FBO_ABSENT = 918_401;
    private static final int FBO_SLOT_ONLY = 918_402;
    private static final int FBO_FULL = 918_403;
    private static final int COLOR_SLOT = 928_401;
    private static final int COLOR_ZERO_SLOT = 928_402;
    private static final int COLOR_UNKNOWN = 928_499;

    @AfterEach
    void forgetRecords() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.framebufferDeleted(FBO_ABSENT);
        table.framebufferDeleted(FBO_SLOT_ONLY);
        table.framebufferDeleted(FBO_FULL);
    }

    @Test
    void noFramebufferAttachesTheNoNameTexture() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        // No record at all: the absent slot-0 read is 0.
        assertFalse(table.attachesColor(FBO_ABSENT, 0));
        // A slot record with slot 0 empty and later slots empty too.
        table.attachColor(FBO_SLOT_ONLY, 2, COLOR_SLOT);
        assertFalse(table.attachesColor(FBO_SLOT_ONLY, 0));
        // Even a fully recorded framebuffer does not attach "no name".
        table.attachColor(FBO_FULL, 0, COLOR_ZERO_SLOT);
        assertFalse(table.attachesColor(FBO_FULL, 0));
    }

    @Test
    void recordedTexturesStillAnswerAttached() {
        FramebufferAttachmentTable table = FramebufferAttachmentTable.current();
        table.attachColor(FBO_SLOT_ONLY, 2, COLOR_SLOT);
        table.attachColor(FBO_FULL, 0, COLOR_ZERO_SLOT);
        assertTrue(table.attachesColor(FBO_SLOT_ONLY, COLOR_SLOT));
        assertTrue(table.attachesColor(FBO_FULL, COLOR_ZERO_SLOT));
        assertFalse(table.attachesColor(FBO_FULL, COLOR_SLOT));
        assertFalse(table.attachesColor(FBO_ABSENT, COLOR_UNKNOWN));
    }
}
