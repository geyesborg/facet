package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The framebuffer domain's record maps and attached-id sets are primitive: the draw
 * submit path looks the bound framebuffer up and tests each sampler texture against
 * its attached set per draw, and attachment points are GL enums while texture ids are
 * guest names, both far outside the {@code Integer} cache, so the boxed collections
 * these replaced allocated a key per lookup (48 bytes per get+contains+attachment-get
 * round in a JDK 25 probe). Semantics must stay identical: absent points answer 0,
 * a texture attached at several points stays in the set until the last point goes,
 * and texture/renderbuffer deletion detaches every point naming the object.
 */
class DirectGlFramebufferPrimitiveMapTest {

    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_DEPTH_ATTACHMENT = 0x8D00;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RENDERBUFFER = 0x8D41;
    private static final int ATTACHMENT_TYPE = 0x8CD0;
    private static final int ATTACHMENT_NAME = 0x8CD1;

    @Test
    void attachmentSemanticsSurvivePrimitiveMaps() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlFramebufferController fb = runtime.framebufferController;
        int fbo = 0;
        for (int i = 0; i < 300; i++) {
            fbo = fb.genFramebuffers();
        }
        assertTrue(fbo > 127, "framebuffer id past the Integer cache");
        fb.bindFramebuffer(GL_FRAMEBUFFER, fbo);
        int tex = 600_001;
        int tex2 = 600_002;
        // Same texture at two colour points, another at depth.
        fb.framebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        fb.framebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 1, GL_TEXTURE_2D, tex, 0);
        fb.framebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, tex2, 0);
        DirectGlRecords.Framebuffer rec = fb.framebuffers.get(fbo);
        assertTrue(rec.attachedTextureIds.contains(tex));
        assertTrue(rec.attachedTextureIds.contains(tex2));
        assertEquals(tex, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, ATTACHMENT_NAME));
        assertEquals(0x1702, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, ATTACHMENT_TYPE));
        assertEquals(0, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 5, ATTACHMENT_NAME),
                "absent point answers 0");
        assertEquals(0, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 5, ATTACHMENT_TYPE));

        // Replacing one point keeps the shared texture attached through the other.
        fb.framebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex2, 0);
        assertTrue(rec.attachedTextureIds.contains(tex), "still attached at colour point 1");
        fb.framebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 1, GL_TEXTURE_2D, 0, 0);
        assertFalse(rec.attachedTextureIds.contains(tex), "last point gone drops the id");

        // Renderbuffer attachment, then deletion detaches it.
        int rb = 0;
        for (int i = 0; i < 300; i++) {
            rb = fb.genRenderbuffers();
        }
        fb.framebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 2, GL_RENDERBUFFER, rb);
        assertTrue(rec.attachedRenderbufferIds.contains(rb));
        assertEquals(rb, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 2, ATTACHMENT_NAME));
        assertEquals(GL_RENDERBUFFER,
                fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 2, ATTACHMENT_TYPE));
        fb.deleteRenderbuffers(rb);
        assertFalse(rec.attachedRenderbufferIds.contains(rb));
        assertEquals(0, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0 + 2, ATTACHMENT_NAME));

        // Texture deletion detaches every point naming it (colour 0 and depth here).
        fb.detachTextureFromFramebuffers(tex2);
        assertFalse(rec.attachedTextureIds.contains(tex2));
        assertEquals(0, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, ATTACHMENT_NAME));
        assertEquals(0, fb.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, ATTACHMENT_NAME));

        assertTrue(fb.isFramebuffer(fbo));
        fb.deleteFramebuffers(fbo);
        assertFalse(fb.isFramebuffer(fbo));
        assertEquals(0, fb.boundFramebufferId(GL_FRAMEBUFFER), "deleting the bound FBO unbinds");
        fb.deleteFramebuffers(fbo); // repeat delete is a no-op
    }

    @Test
    void drawSubmitLookupsDoNotAllocate() {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlFramebufferController fb = runtime.framebufferController;
        int[] fbos = new int[256];
        for (int i = 0; i < 600; i++) {
            int fbo = fb.genFramebuffers();
            if (i >= 600 - 256) {
                fbos[i - (600 - 256)] = fbo;
                fb.namedFramebufferTexture(fbo, GL_COLOR_ATTACHMENT0, 600_000 + (i - (600 - 256)), 0);
            }
        }
        int rounds = 100_000;
        long sum = 0;
        for (int r = 0; r < rounds; r++) {
            int i = r & 255;
            DirectGlRecords.Framebuffer rec = fb.framebuffers.get(fbos[i]);
            if (rec != null && rec.attachedTextureIds.contains(600_000 + i)) {
                sum += rec.textureAttachments.get(GL_COLOR_ATTACHMENT0);
            }
        }
        long thread = Thread.currentThread().threadId();
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int r = 0; r < rounds; r++) {
            int i = r & 255;
            DirectGlRecords.Framebuffer rec = fb.framebuffers.get(fbos[i]);
            if (rec != null && rec.attachedTextureIds.contains(600_000 + i)) {
                sum += rec.textureAttachments.get(GL_COLOR_ATTACHMENT0);
            }
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;
        long expected = 0;
        for (int r = 0; r < rounds; r++) {
            expected += 600_000 + (r & 255);
        }
        assertEquals(expected * 2, sum, "every lookup answered the filed record, every round");
        assertTrue(allocated < 64 * 1024,
                "lookup path allocated " + allocated + " bytes over " + rounds + " rounds");
    }
}
