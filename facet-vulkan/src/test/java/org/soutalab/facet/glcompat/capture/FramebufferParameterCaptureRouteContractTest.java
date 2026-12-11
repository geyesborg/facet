package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMFramebuffer;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Framebuffer default parameters (ARB_framebuffer_no_attachments): {@code
 * glFramebufferParameteri} was a SEM_NOOP row with no direct route and the DSA
 * spelling was unregistered, so a no-attachments FBO never recorded its default
 * shape, {@code glGetFramebufferParameteriv} read back the generic zero, and
 * completeness stayed missing-attachment. Both spellings now land in the FBO
 * record's ledger and read back from it.
 */
final class FramebufferParameterCaptureRouteContractTest {

    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_FRAMEBUFFER_COMPLETE = 0x8CD5;
    private static final int GL_FRAMEBUFFER_DEFAULT_WIDTH = 0x9310;
    private static final int GL_FRAMEBUFFER_DEFAULT_HEIGHT = 0x9311;
    private static final int GL_FRAMEBUFFER_DEFAULT_SAMPLES = 0x9313;
    private static final int GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS = 0x9314;

    private static void dispatch(String name, long... args) throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry entry = ctor.newInstance();
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        Map<String, Integer> ids = DirectGlCaptureEntry.ids();
        long[] slots = new long[16];
        System.arraycopy(args, 0, slots, 0, args.length);
        dispatch.invoke(entry, DirectGlCaptureEntry.row(ids.get(name)), slots);
    }

    @Test
    void boundSetterLandsInLedgerAndCompletesAttachmentlessFbo() throws Exception {
        int[] fbo = new int[1];
        GLSMFramebuffer.glGenFramebuffers(fbo);
        try {
            GLSMFramebuffer.glBindFramebuffer(GL_FRAMEBUFFER, fbo[0]);
            long before = DirectGlCaptureEntry.unimplementedNoopArrivals("glFramebufferParameteri");
            dispatch("glFramebufferParameteri", GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_WIDTH, 320);
            dispatch("glFramebufferParameteri", GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_HEIGHT, 240);
            assertEquals(before, DirectGlCaptureEntry.unimplementedNoopArrivals("glFramebufferParameteri"),
                    "routed setter must not count as an unimplemented arrival");
            assertTrue(DirectGlCaptureEntry.isImplemented("glFramebufferParameteri"));
            assertEquals(320, GLSMFramebuffer.glGetFramebufferParameteri(
                    GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_WIDTH));
            assertEquals(240, GLSMFramebuffer.glGetFramebufferParameteri(
                    GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_HEIGHT));
            assertEquals(1, GLSMFramebuffer.glGetFramebufferParameteri(
                    GL_FRAMEBUFFER, GL_FRAMEBUFFER_DEFAULT_FIXED_SAMPLE_LOCATIONS),
                    "fixed-sample-locations defaults to TRUE");
            assertEquals(GL_FRAMEBUFFER_COMPLETE, GLSMFramebuffer.glCheckFramebufferStatus(GL_FRAMEBUFFER),
                    "attachmentless FBO with positive defaults is complete");
            GLSMFramebuffer.glBindFramebuffer(GL_FRAMEBUFFER, 0);
        } finally {
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
        }
    }

    @Test
    void namedSetterLandsOnUnboundFbo() throws Exception {
        int[] fbo = new int[1];
        GLSMFramebuffer.glGenFramebuffers(fbo);
        try {
            long before = DirectGlCaptureEntry.unimplementedNoopArrivals("glNamedFramebufferParameteri");
            dispatch("glNamedFramebufferParameteri", fbo[0], GL_FRAMEBUFFER_DEFAULT_WIDTH, 128);
            dispatch("glNamedFramebufferParameteri", fbo[0], GL_FRAMEBUFFER_DEFAULT_SAMPLES, 4);
            assertEquals(before, DirectGlCaptureEntry.unimplementedNoopArrivals("glNamedFramebufferParameteri"));
            assertTrue(DirectGlCaptureEntry.isImplemented("glNamedFramebufferParameteri"));
            assertTrue(DirectGlCaptureEntry.isImplemented("glGetNamedFramebufferParameteriv"));
            assertEquals(128, GLSMFramebuffer.glGetNamedFramebufferParameteri(
                    fbo[0], GL_FRAMEBUFFER_DEFAULT_WIDTH));
            assertEquals(4, GLSMFramebuffer.glGetNamedFramebufferParameteri(
                    fbo[0], GL_FRAMEBUFFER_DEFAULT_SAMPLES));
        } finally {
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
        }
    }
}
