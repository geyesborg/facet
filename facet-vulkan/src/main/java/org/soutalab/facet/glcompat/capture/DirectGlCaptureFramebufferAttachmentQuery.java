package org.soutalab.facet.glcompat.capture;

import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.FramebufferAttachmentTable;
import org.soutalab.facet.vulkan.FramebufferBindings;

/**
 * The {@code glGetFramebufferAttachmentParameter*} query answers split out of
 * {@link DirectGlCaptureEntry} (issue #449).
 *
 * <p>Pure structural split, no behaviour change: a colour attachment the game
 * itself reported is still answered with its texture from
 * {@link FramebufferAttachmentTable}, an attachment with no recorded colour
 * texture still answers GL_NONE / 0, and the owning entry keeps thin
 * delegating wrappers with the original signatures.
 */
final class DirectGlCaptureFramebufferAttachmentQuery {

    /**
     * {@code glGetFramebufferAttachmentParameteriv} (and its named form): a colour attachment
     * the game itself reported is answered with its texture, from the attachment table.
     */
    static void framebufferAttachmentParameter(boolean named, int framebufferOrTarget, int attachment,
            int pname, long out) {
        if (out == 0L) {
            return;
        }
        MemoryUtil.memPutInt(out, framebufferAttachmentAnswer(named, framebufferOrTarget, attachment, pname));
    }

    static int framebufferAttachmentAnswer(boolean named, int framebufferOrTarget, int attachment,
            int pname) {
        int framebuffer = named ? framebufferOrTarget
                : (framebufferOrTarget == 0x8CA8 ? FramebufferBindings.current().readFramebuffer()
                        : FramebufferBindings.current().drawFramebuffer());
        int slot = DirectGlCaptureFramebufferAttachment.colorAttachmentSlot(attachment);
        int colorTexture = 0;
        if (framebuffer != 0 && slot >= 0) {
            colorTexture = FramebufferAttachmentTable.current().colorSlot(framebuffer, slot);
        }
        boolean colorAttached = colorTexture != 0;
        if (pname == 0x8CD0) { // GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE
            return colorAttached ? 0x1702 : 0; // GL_TEXTURE / GL_NONE
        }
        if (pname == 0x8CD1) { // GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME
            return colorAttached ? colorTexture : 0;
        }
        return 0;
    }

}
