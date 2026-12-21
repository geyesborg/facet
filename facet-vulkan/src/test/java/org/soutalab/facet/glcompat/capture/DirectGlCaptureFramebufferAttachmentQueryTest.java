package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the #449 split owner: the framebuffer attachment query answers
 * live in {@code DirectGlCaptureFramebufferAttachmentQuery}. A named query
 * against framebuffer 0 has no recorded colour attachment, so OBJECT_TYPE
 * answers GL_NONE and every other pname answers 0, and the parameter write
 * path stores exactly the queried answer.
 */
final class DirectGlCaptureFramebufferAttachmentQueryTest {

    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE = 0x8CD0;
    private static final int GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME = 0x8CD1;

    @Test
    void framebufferZeroKeepsTheUnattachedAnswers() {
        assertEquals(0, DirectGlCaptureFramebufferAttachmentQuery.framebufferAttachmentAnswer(
                true, 0, GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
        assertEquals(0, DirectGlCaptureFramebufferAttachmentQuery.framebufferAttachmentAnswer(
                true, 0, GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME));
        assertEquals(0, DirectGlCaptureFramebufferAttachmentQuery.framebufferAttachmentAnswer(
                true, 0, GL_COLOR_ATTACHMENT0, 0x9999));
    }

    @Test
    void framebufferAttachmentParameterWritesTheAnswerAndIgnoresNullOut() {
        ByteBuffer out = MemoryUtil.memAlloc(4);
        try {
            long addr = MemoryUtil.memAddress(out);
            DirectGlCaptureFramebufferAttachmentQuery.framebufferAttachmentParameter(
                    true, 0, GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE, addr);
            assertEquals(0, MemoryUtil.memGetInt(addr));
        } finally {
            MemoryUtil.memFree(out);
        }
        // A null out pointer is a no-op, not a crash.
        DirectGlCaptureFramebufferAttachmentQuery.framebufferAttachmentParameter(
                true, 0, GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE, 0L);
    }
}
