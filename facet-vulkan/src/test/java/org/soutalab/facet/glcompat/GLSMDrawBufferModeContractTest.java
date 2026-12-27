package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * glDrawBuffer/glReadBuffer mode contract: a mode that names no buffer
 * (not GL_NONE, a default-framebuffer buffer, an auxiliary buffer, or a
 * colour attachment in Facet's 32-slot framebuffer table) is
 * GL_INVALID_ENUM with state unchanged. Recording it installed a value
 * the GL_DRAW_BUFFER query answered back, routed the bound
 * framebuffer's draws to a buffer that does not exist, and replayed
 * from any display list that recorded it. The read seat's set is
 * narrower: GL_LEFT/GL_RIGHT/GL_FRONT_AND_BACK name a pair and cannot
 * be read from.
 */
final class GLSMDrawBufferModeContractTest {

    private static final int GL_NONE = 0;
    private static final int GL_FRONT_LEFT = 0x0400;
    private static final int GL_BACK = 0x0405;
    private static final int GL_FRONT_AND_BACK = 0x0408;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_COMPILE = 0x1300;
    private static final int BAD = 0x1234;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780216;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
    }

    @Test
    void undefinedDrawBufferModeIsDroppedWithoutMutating() {
        int before = GLStateManager.ctx().drawBuffer.getValue();
        assertDoesNotThrow(() -> {
            GLSMFramebuffer.glDrawBuffer(BAD);
            GLSMFramebuffer.glDrawBuffer(-1);
            // One past the last colour attachment in the 32-slot table.
            GLSMFramebuffer.glDrawBuffer(GL_COLOR_ATTACHMENT0 + 32);
        });
        assertEquals(before, GLStateManager.ctx().drawBuffer.getValue(),
                "an undefined glDrawBuffer mode must not move the recorded buffer");
    }

    @Test
    void undefinedDrawBufferModeIsNotRecordedIntoADisplayList() {
        int before = GLStateManager.ctx().drawBuffer.getValue();
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> GLSMFramebuffer.glDrawBuffer(BAD));
        DisplayListManager.glEndList();
        assertDoesNotThrow(() -> DisplayListManager.glCallList(LIST_ID));
        assertEquals(before, GLStateManager.ctx().drawBuffer.getValue(),
                "display-list replay must not install an undefined mode");
    }

    @Test
    void definedDrawBufferModesStillApply() {
        int before = GLStateManager.ctx().drawBuffer.getValue();
        try {
            for (int mode : new int[] {GL_NONE, GL_FRONT_LEFT, GL_BACK, GL_FRONT_AND_BACK,
                    GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT0 + 31}) {
                GLSMFramebuffer.glDrawBuffer(mode);
                assertEquals(mode, GLStateManager.ctx().drawBuffer.getValue(),
                        "defined mode 0x" + Integer.toHexString(mode) + " still applies");
            }
        } finally {
            GLSMFramebuffer.glDrawBuffer(before);
        }
    }

    @Test
    void readBufferRefusesUndefinedAndPairModes() {
        // No recorded read state is observable from here; the pin is that
        // the refused calls are dropped quietly and defined modes pass.
        assertDoesNotThrow(() -> {
            GLSMFramebuffer.glReadBuffer(BAD);
            GLSMFramebuffer.glReadBuffer(GL_FRONT_AND_BACK);
            GLSMFramebuffer.glReadBuffer(GL_BACK);
            GLSMFramebuffer.glReadBuffer(GL_COLOR_ATTACHMENT0);
        });
    }
}
