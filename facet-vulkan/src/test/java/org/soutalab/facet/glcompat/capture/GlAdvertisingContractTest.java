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
        assertEquals("glClipControl", table.get(table.size() - 1).name);
        assertEquals("glDispatchComputeIndirect", table.get(table.size() - 2).name);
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
