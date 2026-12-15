package org.soutalab.facet.glcompat.capture;

import org.soutalab.facet.vulkan.FramebufferAttachmentTable;
import org.soutalab.facet.vulkan.FramebufferBindings;
import org.soutalab.facet.vulkan.Lane2ImmediateRecorder;

/**
 * The framebuffer attachment record split out of {@link DirectGlCaptureEntry}
 * (issue #449; the section was ported from the monolith as E4-b2).
 *
 * <p>Pure structural split, no behaviour change: the bound-framebuffer attach
 * (colour slots, the shared depth record and the counted mip-level refusal) and
 * the named (DSA) attach keep the same seats, log lines and backend notification.
 * The owning entry keeps thin delegating wrappers, and the bounded log/refusal
 * counters stay on the entry (tests read {@code framebufferLevelRefusals} there
 * by reflection).
 */
final class DirectGlCaptureFramebufferAttachment {

    static void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        int framebuffer = target == 0x8CA8 ? FramebufferBindings.current().readFramebuffer() : FramebufferBindings.current().drawFramebuffer();
        if (framebuffer == 0) {
            return;
        }
        if (level != 0) {
            // A mip-level attachment is not recorded: the backend resolves an attachment at level 0, so
            // recording this one would publish the texture as if its level-0 pixels were the level the caller
            // named. Refused by name and counted instead of silently dropped.
            DirectGlCaptureEntry.framebufferLevelRefusals++;
            if (DirectGlCaptureEntry.framebufferLevelRefusalLogs < 8) {
                DirectGlCaptureEntry.framebufferLevelRefusalLogs++;
                System.out.println("[Facet] FACET_RAW_FBO_LEVEL framebuffer=" + framebuffer
                        + " attachment=0x" + Integer.toHexString(attachment) + " texture=" + texture
                        + " level=" + level + " refused=level-not-recorded");
            }
            return;
        }
        // Depth attachments have their own record (see framebufferDepthTextures): they are not sampled as
        // colour, but the backend keys its shared depth storage from the texture named here.
        if (isDepthAttachment(attachment)) {
            FramebufferAttachmentTable.current().attachDepth(framebuffer, texture);
            if (texture != 0 && DirectGlCaptureEntry.framebufferDepthAttachmentLogs < 8) {
                DirectGlCaptureEntry.framebufferDepthAttachmentLogs++;
                System.out.println("[Facet] FACET_RAW_FBO_DEPTH framebuffer=" + framebuffer
                        + " depthTexture=" + texture
                        + " depthAttachments=" + FramebufferAttachmentTable.current().depthTextureCount());
            }
            // The depth attach completes most framebuffers' records (colour went on first), so it is a
            // registration point too: a framebuffer whose binds never reach the renderer's bind report still
            // gets its identity, pair and shared-depth borrow from here.
            Object backend = org.soutalab.facet.vulkan.FacetBackends.current();
            Lane2ImmediateRecorder vulkan = DirectGlCaptureEntry.vulkanBackend();
            if (vulkan != null) {
                vulkan.facet$rawAttachmentChanged(framebuffer);
            }
            return;
        }
        // Colour attachments: every colour slot is recorded (GL_COLOR_ATTACHMENT0+i,
        // i < COLOR_ATTACHMENT_SLOTS), because a mod's render target can attach several colour textures and
        // write more than one in a pass; slot 0 additionally feeds the single-texture record above, which is
        // the one the sampling resolution has always read.
        int slot = colorAttachmentSlot(attachment);
        if (slot < 0) {
            return;
        }
        FramebufferAttachmentTable.current().attachColor(framebuffer, slot, texture);
        // After the record update, not before: the backend's registration reads the record this call just wrote
        // (it used to be notified first and so registered the previous attachment, or none).
        Object backend = org.soutalab.facet.vulkan.FacetBackends.current();
        Lane2ImmediateRecorder vulkan = DirectGlCaptureEntry.vulkanBackend();
            if (vulkan != null) {
            vulkan.facet$rawAttachmentChanged(framebuffer);
        }
        if (texture == 0) return;
        if (DirectGlCaptureEntry.framebufferAttachmentLogs < 8) {
            DirectGlCaptureEntry.framebufferAttachmentLogs++;
            System.out.println("[Facet] FACET_RAW_FBO framebuffer=" + framebuffer + " slot=" + slot
                    + " colorTexture=" + texture
                    + " textarget=0x" + Integer.toHexString(textarget) + " level=" + level
                    + " colorAttachments=" + FramebufferAttachmentTable.current().colorTextureCount());
        }
    }

    static boolean isDepthAttachment(int attachment) {
        return attachment == 0x8D00 || attachment == 0x821A; // DEPTH_ATTACHMENT / DEPTH_STENCIL_ATTACHMENT
    }

    static int colorAttachmentSlot(int attachment) {
        int slot = (attachment & 0xFFFF) - 0x8CE0; // COLOR_ATTACHMENT0
        return slot >= 0 && slot < DirectGlCaptureEntry.COLOR_ATTACHMENT_SLOTS ? slot : -1;
    }

    /** The transformer's named-framebuffer texture route (the DSA spelling). */
    public static void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        if (framebuffer == 0 || level != 0) {
            return;
        }
        if (isDepthAttachment(attachment)) {
            FramebufferAttachmentTable.current().attachDepth(framebuffer, texture);
        } else {
            int slot = colorAttachmentSlot(attachment);
            if (slot < 0) {
                return;
            }
            FramebufferAttachmentTable.current().attachColor(framebuffer, slot, texture);
        }
        Lane2ImmediateRecorder vulkan = DirectGlCaptureEntry.vulkanBackend();
        if (vulkan != null) {
            vulkan.facet$rawAttachmentChanged(framebuffer);
        }
    }

}
