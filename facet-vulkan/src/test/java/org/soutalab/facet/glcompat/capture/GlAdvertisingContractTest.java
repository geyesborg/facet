package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The capability ledger's contract after the GL45 advertising disposition (2026-11-30): the
 * commands a mod GL profile may require are provably implemented, a registered-but-unrouted
 * no-op is provably not an implementation, and the two rows the disposition added sit at the
 * very end of the table (registration order is id order - appending is the only move that
 * renumbers nothing). The profile census charges Breaches only while a profile is active.
 */
class GlAdvertisingContractTest {

    /** fp2's measured post-3.3 actual-use set - the profile's required set (census, 2026-11-30). */
    private static final String[] FP2_REQUIRED = {
            "glDispatchCompute", "glDispatchComputeIndirect",
            "glMultiDrawElementsIndirect", "glMultiDrawArraysIndirect",
            "glDrawElementsIndirect", "glMemoryBarrier", "glClipControl"};

    @AfterEach
    void reset() {
        ModProfileCensus.resetForTest();
    }

    @Test
    void fp2RequiredCommandsAreImplemented() {
        for (String command : FP2_REQUIRED) {
            assertTrue(DirectGlCaptureEntry.isImplemented(command),
                    command + " must be implemented before the fp2 profile may fire");
        }
    }

    @Test
    void unimplementedNamesDoNotPassAsImplemented() {
        // Not registered at all.
        assertFalse(DirectGlCaptureEntry.isImplemented("glDrawTransformFeedback"));
        assertFalse(DirectGlCaptureEntry.isImplemented("glNoSuchFunction"));
        // Registered as a plain no-op with no route: a counted arrival, not an implementation.
        assertFalse(DirectGlCaptureEntry.isImplemented("glDrawPixels"));
        // The name this assertion used to name, glTextureBarrier, gained its route to the
        // barrier door under the texture-fetch bit (surface routing, 2026-12-01), so it
        // passes now - the ledger records the implementation, not the habit.
        assertTrue(DirectGlCaptureEntry.isImplemented("glTextureBarrier"));
    }

    @Test
    void newRowsAreAppendedAtTheEndOfTheTable() {
        java.util.List<GlFn> table = DirectGlCaptureEntry.table();
        int n = table.size();
        // GL45 advertising disposition (2026-11-30) rows remain unshifted before the 8 FBO rows
        // appended on 2026-12-07, the 5 sampler rows appended by e97, the 4
        // indexed-raster rows appended on 2026-12-11, the 2 DSA framebuffer-
        // parameter rows appended by e104 and the glMaterialiv row appended
        // by q-1303 (registration order is id order - appending renumbers nothing).
        assertEquals("glDispatchComputeIndirect", table.get(n - 22).name);
        assertEquals("glClipControl", table.get(n - 21).name);
        assertEquals("glFramebufferTexture1DEXT", table.get(n - 20).name);
        assertEquals("glFramebufferTexture3DEXT", table.get(n - 19).name);
        assertEquals("glFramebufferTexture1DARB", table.get(n - 18).name);
        assertEquals("glFramebufferTexture3DARB", table.get(n - 17).name);
        assertEquals("glGetFramebufferAttachmentParameterivEXT", table.get(n - 16).name);
        assertEquals("glGetFramebufferAttachmentParameterivARB", table.get(n - 15).name);
        assertEquals("glGetRenderbufferParameterivEXT", table.get(n - 14).name);
        assertEquals("glGetRenderbufferParameterivARB", table.get(n - 13).name);
        assertEquals("glSamplerParameterfv", table.get(n - 12).name);
        assertEquals("glGetSamplerParameteriv", table.get(n - 11).name);
        assertEquals("glGetSamplerParameterfv", table.get(n - 10).name);
        assertEquals("glGetSamplerParameterIiv", table.get(n - 9).name);
        assertEquals("glGetSamplerParameterIuiv", table.get(n - 8).name);
        assertEquals("glViewportIndexedf", table.get(n - 7).name);
        assertEquals("glScissorIndexed", table.get(n - 6).name);
        assertEquals("glDepthRangeIndexed", table.get(n - 5).name);
        assertEquals("glMinSampleShading", table.get(n - 4).name);
        assertEquals("glNamedFramebufferParameteri", table.get(n - 3).name);
        assertEquals("glGetNamedFramebufferParameteriv", table.get(n - 2).name);
        assertEquals("glMaterialiv", table.get(n - 1).name);
    }

    @Test
    void breachIsChargedOnlyWhileAProfileIsActive() {
        ModProfileCensus.noteBreach("before any firing");
        assertEquals(0, ModProfileCensus.breachCount());
        assertTrue(ModProfileCensus.profileSummary().contains("modProfiles=[]"));

        ModProfileCensus.noteFiring("fp2-opengl45");
        assertTrue(ModProfileCensus.fired("fp2-opengl45"));
        ModProfileCensus.noteBreach("refusal compile_failed");
        ModProfileCensus.noteBreach("drop no_program");
        assertEquals(2, ModProfileCensus.breachCount());

        String summary = ModProfileCensus.profileSummary();
        assertTrue(summary.contains("modProfiles=[fp2-opengl45]"), summary);
        assertTrue(summary.contains("modProfileFirings=1"), summary);
        assertTrue(summary.contains("modProfileBreaches=2"), summary);
    }
}
