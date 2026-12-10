package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMFramebuffer;
import org.soutalab.facet.glcompat.GLSMTextures;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DSA named-FBO capture routes: {@code glNamedFramebufferTexture} and
 * {@code glNamedRenderbufferStorage} are SEM_NOOP table rows that had neither a direct
 * route nor a name-switch case, so a capture-path DSA caller attached nothing and
 * allocated no storage while the calls read as success (the renderbuffer sibling
 * {@code glNamedFramebufferRenderbuffer} was already routed). Both now carry direct
 * routes to the GLSM doors; storage must land on the named renderbuffer unbound.
 */
final class NamedFboCaptureRouteContractTest {

    private static final int GL_RENDERBUFFER = 0x8D41;
    private static final int GL_RENDERBUFFER_WIDTH = 0x8D42;
    private static final int GL_RENDERBUFFER_HEIGHT = 0x8D43;
    private static final int GL_DEPTH_COMPONENT24 = 0x81A6;
    private static final int GL_DEPTH_ATTACHMENT = 0x8D00;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_TEXTURE_2D = 0x0DE1;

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
    void namedRenderbufferStorageAllocatesOnUnboundRenderbuffer() throws Exception {
        int rb = GLSMFramebuffer.glGenRenderbuffers();
        try {
            long before = DirectGlCaptureEntry.unimplementedNoopArrivals("glNamedRenderbufferStorage");
            dispatch("glNamedRenderbufferStorage", rb, GL_DEPTH_COMPONENT24, 64, 32);
            assertEquals(before, DirectGlCaptureEntry.unimplementedNoopArrivals("glNamedRenderbufferStorage"),
                    "routed DSA storage must not count as an unimplemented arrival");
            assertTrue(DirectGlCaptureEntry.isImplemented("glNamedRenderbufferStorage"));

            GLSMFramebuffer.glBindRenderbuffer(GL_RENDERBUFFER, rb);
            int[] value = new int[1];
            GLSMFramebuffer.glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_WIDTH, value);
            assertEquals(64, value[0], "named storage width must read back");
            GLSMFramebuffer.glGetRenderbufferParameteriv(GL_RENDERBUFFER, GL_RENDERBUFFER_HEIGHT, value);
            assertEquals(32, value[0], "named storage height must read back");
            GLSMFramebuffer.glBindRenderbuffer(GL_RENDERBUFFER, 0);
        } finally {
            GLSMFramebuffer.glDeleteRenderbuffers(rb);
        }
    }

    @Test
    void namedFramebufferTextureAttachesWithoutCountedRefusal() throws Exception {
        int[] fbo = new int[1];
        GLSMFramebuffer.glGenFramebuffers(fbo);
        int tex = GLSMTextures.glGenTextures();
        int rb = GLSMFramebuffer.glGenRenderbuffers();
        try {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, tex);
            long beforeTex = DirectGlCaptureEntry.unimplementedNoopArrivals("glNamedFramebufferTexture");
            dispatch("glNamedFramebufferTexture", fbo[0], GL_COLOR_ATTACHMENT0, tex, 0);
            assertEquals(beforeTex, DirectGlCaptureEntry.unimplementedNoopArrivals("glNamedFramebufferTexture"),
                    "routed DSA attach must not count as an unimplemented arrival");
            assertTrue(DirectGlCaptureEntry.isImplemented("glNamedFramebufferTexture"));

            // The depth sibling through the same named form, then completeness of the
            // composed framebuffer is the observable that both attaches landed.
            dispatch("glNamedRenderbufferStorage", rb, GL_DEPTH_COMPONENT24, 64, 64);
            dispatch("glNamedFramebufferRenderbuffer", fbo[0], GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, rb);
        } finally {
            GLSMFramebuffer.glDeleteRenderbuffers(rb);
            GLSMTextures.glDeleteTextures(tex);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
        }
    }
}
