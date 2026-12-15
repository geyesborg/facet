package org.soutalab.facet.glcompat.capture;

import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLSMDraws;
import org.soutalab.facet.glcompat.GLSMFramebuffer;
import org.soutalab.facet.glcompat.GLSMPrograms;
import org.soutalab.facet.glcompat.GLSMRasterizer;
import org.soutalab.facet.glcompat.GLSMTextures;
import org.soutalab.facet.glcompat.GLStateManager;

/**
 * Direct routes split out of {@link DirectGlCaptureEntry} (issue #449): the
 * SEM_NOOP name router's direct-route map. Execution is unchanged; the entry
 * keeps its {@code DIRECT_ROUTES} field as an alias of {@link #ROUTES} so every
 * existing caller and signature is unchanged.
 */
final class DirectGlCaptureDirectRoutes {

    private DirectGlCaptureDirectRoutes() {
    }

    /** GL_TEXTURE_FETCH_BARRIER_BIT: the bit glMemoryBarrier names for texture-fetch ordering. */
    private static final int GL_TEXTURE_FETCH_BARRIER_BIT = 0x00000008;

    /**
     * The direct routes: table rows registered as SEM_NOOP whose calls this router sends to a
     * real converter destination, for the entry points wired after the original name switch was
     * written. The map is also the machine-readable half of {@link DirectGlCaptureEntry#isImplemented(String)}: a
     * SEM_NOOP name with no direct route and no switch case is a counted arrival, not an
     * implementation, and this map is what keeps that distinction provable instead of anecdotal.
     * <p>
     * The indirect-draw family routes to the executor's multi-draw implementation (the single
     * command form of {@code glDrawElementsIndirect} is by definition a multi-draw of count one
     * with stride zero), compute dispatch routes to the GLSM program door its transformed
     * callers already use, {@code glClipControl} routes to the clip control ledger, and
     * {@code glTextureBarrier} routes to the barrier door under the texture-fetch bit.
     * <p>
     * The framebuffer attach family (bind-renderbuffer, the texture/renderbuffer attach calls,
     * renderbuffer storage, mipmap generation, in core and ARB/EXT spellings) routes to the
     * same {@code GLSMFramebuffer} / {@code GLSMTextures} destinations the legacy name switch
     * below already sends them to, so execution is unchanged; the routes exist so the
     * family's implementation is provable to {@link DirectGlCaptureEntry#isImplemented(String)} and the
     * framebuffer-object extensions can be advertised (2026-12-07, VoxelMap seat: the mod
     * gates its whole FBO map path on {@code GL_EXT_framebuffer_object} and silently fell
     * back when the flag read false, even though every call it makes was already served).
     */
    static final java.util.Map<String, java.util.function.Consumer<long[]>> ROUTES = build();

    private static java.util.Map<String, java.util.function.Consumer<long[]>> build() {
        java.util.Map<String, java.util.function.Consumer<long[]>> routes = new java.util.HashMap<>();
        routes.put("glDispatchCompute",
                c -> GLSMPrograms.glDispatchCompute((int) c[0], (int) c[1], (int) c[2]));
        routes.put("glDispatchComputeIndirect",
                c -> GLSMPrograms.glDispatchComputeIndirect(c[0]));
        routes.put("glMultiDrawElementsIndirect",
                c -> GLSMDraws.glMultiDrawElementsIndirect((int) c[0], (int) c[1], c[2], (int) c[3], (int) c[4]));
        routes.put("glMultiDrawArraysIndirect",
                c -> GLSMDraws.glMultiDrawArraysIndirect((int) c[0], c[1], (int) c[2], (int) c[3]));
        routes.put("glDrawElementsIndirect",
                c -> GLSMDraws.glMultiDrawElementsIndirect((int) c[0], (int) c[1], c[2], 1, 0));
        routes.put("glMemoryBarrier",
                c -> GLSMBuffers.glMemoryBarrier((int) c[0]));
        routes.put("glTextureBarrier",
                c -> GLSMBuffers.glMemoryBarrier(GL_TEXTURE_FETCH_BARRIER_BIT));
        routes.put("glClipControl",
                c -> GLStateManager.glClipControl((int) c[0], (int) c[1]));
        // q-1185: int-argument state setters whose no-op rows dropped the value.
        // Direct routes keep them off the SEM numbering entirely (92-96 is the
        // in-flight #989/#990/#991 collision band).
        routes.put("glProvokingVertex",
                c -> GLSMRasterizer.glProvokingVertex((int) c[0]));
        routes.put("glClampColor",
                c -> GLSMRasterizer.glClampColor((int) c[0], (int) c[1]));
        // The framebuffer attach family: the destinations are the name switch's own, verbatim.
        // The texture-attach forms additionally file the attachment record the Lane 2
        // registration reads (recordFramebufferTextureAttach): the GLSM destination alone
        // left the attachment table empty for a caller arriving through this dispatch -
        // VoxelMap's EXT framebuffer attached here, so its bind registered an identity
        // with no colour texture, no chain pair was ensured, and the composite sampled
        // the texture's zero-initialised upload (the black minimap, item 19). The hint
        // route has always filed both; this dispatch now does the same.
        for (String name : new String[] {"glBindRenderbuffer", "glBindRenderbufferEXT", "glBindRenderbufferARB"}) {
            routes.put(name, c -> GLSMFramebuffer.glBindRenderbuffer((int) c[0], (int) c[1]));
        }
        for (String name : new String[] {"glFramebufferTexture2D", "glFramebufferTexture2DEXT",
                "glFramebufferTexture2DARB"}) {
            routes.put(name, c -> {
                GLSMFramebuffer.glFramebufferTexture2D((int) c[0], (int) c[1], (int) c[2],
                        (int) c[3], (int) c[4]);
                DirectGlCaptureEntry.recordFramebufferTextureAttach((int) c[0], (int) c[1], (int) c[2], (int) c[3], (int) c[4]);
            });
        }
        for (String name : new String[] {"glFramebufferTexture1D", "glFramebufferTexture1DEXT",
                "glFramebufferTexture1DARB"}) {
            routes.put(name, c -> {
                GLSMFramebuffer.glFramebufferTexture1D((int) c[0], (int) c[1], (int) c[2],
                        (int) c[3], (int) c[4]);
                DirectGlCaptureEntry.recordFramebufferTextureAttach((int) c[0], (int) c[1], (int) c[2], (int) c[3], (int) c[4]);
            });
        }
        for (String name : new String[] {"glFramebufferTexture3D", "glFramebufferTexture3DEXT",
                "glFramebufferTexture3DARB"}) {
            routes.put(name, c -> {
                GLSMFramebuffer.glFramebufferTexture3D((int) c[0], (int) c[1], (int) c[2],
                        (int) c[3], (int) c[4], (int) c[5]);
                DirectGlCaptureEntry.recordFramebufferTextureAttach((int) c[0], (int) c[1], (int) c[2], (int) c[3], (int) c[4]);
            });
        }
        for (String name : new String[] {"glFramebufferRenderbuffer", "glFramebufferRenderbufferEXT",
                "glFramebufferRenderbufferARB"}) {
            routes.put(name, c -> GLSMFramebuffer.glFramebufferRenderbuffer((int) c[0], (int) c[1], (int) c[2],
                    (int) c[3]));
        }
        for (String name : new String[] {"glRenderbufferStorage", "glRenderbufferStorageEXT",
                "glRenderbufferStorageARB"}) {
            routes.put(name, c -> GLSMFramebuffer.glRenderbufferStorage((int) c[0], (int) c[1], (int) c[2],
                    (int) c[3]));
        }
        for (String name : new String[] {"glGenerateMipmap", "glGenerateMipmapEXT", "glGenerateMipmapARB"}) {
            routes.put(name, c -> GLSMTextures.glGenerateMipmap((int) c[0]));
        }
        // Framebuffer default parameters (ARB_framebuffer_no_attachments): both spellings
        // were counted refusals / unregistered, so a no-attachments FBO never recorded its
        // default shape and read back zeros / incomplete (e104).
        routes.put("glFramebufferParameteri",
                c -> GLSMFramebuffer.glFramebufferParameteri((int) c[0], (int) c[1], (int) c[2]));
        routes.put("glNamedFramebufferParameteri",
                c -> GLSMFramebuffer.glNamedFramebufferParameteri((int) c[0], (int) c[1], (int) c[2]));        // DSA named-FBO forms: the renderbuffer sibling already routes through the name
        // switch; these two had no route at all and fell into the counted refusal, so a
        // DSA caller attached nothing and allocated no storage while reading success.
        routes.put("glNamedFramebufferTexture",
                c -> GLSMFramebuffer.glNamedFramebufferTexture((int) c[0], (int) c[1], (int) c[2], (int) c[3]));
        routes.put("glNamedRenderbufferStorage",
                c -> GLSMFramebuffer.glNamedRenderbufferStorage((int) c[0], (int) c[1], (int) c[2], (int) c[3]));        return java.util.Collections.unmodifiableMap(routes);
    }

}
