package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;

/**
 * An untracked client-state cap warns once, and naming it again builds no warning text. Vanilla toggles several of
 * them in turn around every mob, so a guard that remembers only the last cap never holds. Drives the real
 * glEnableClientState / glDisableClientState entry points.
 */
class UntrackedClientCapWarningContractTest {
    private static final int GL_COLOR_MATERIAL = 0x0B57;
    private static final int GL_NORMALIZE = 0x0BA1;
    private static final int GL_RESCALE_NORMAL = 0x803A;

    private static void toggleLikeAMob() {
        GLSMVertexInput.glEnableClientState(GL_COLOR_MATERIAL);
        GLSMVertexInput.glEnableClientState(GL_RESCALE_NORMAL);
        GLSMVertexInput.glEnableClientState(GL_NORMALIZE);
        GLSMVertexInput.glDisableClientState(GL_NORMALIZE);
        GLSMVertexInput.glDisableClientState(GL_RESCALE_NORMAL);
        GLSMVertexInput.glDisableClientState(GL_COLOR_MATERIAL);
    }

    @Test
    void eachCapWarnsOnce() {
        assertTrue(GLSMVertexInput.firstUntrackedClientCapWarning(0x7F000001));
        assertTrue(GLSMVertexInput.firstUntrackedClientCapWarning(0x7F000002));
        assertFalse(GLSMVertexInput.firstUntrackedClientCapWarning(0x7F000001));
        assertFalse(GLSMVertexInput.firstUntrackedClientCapWarning(0x7F000002));
    }

    @Test
    void alternatingUntrackedCapsAllocateNothingOnceWarned() {
        for (int i = 0; i < 20_000; i++) {
            toggleLikeAMob();
        }
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().threadId();
        int rounds = 20_000;
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < rounds; i++) {
            toggleLikeAMob();
        }
        long allocated = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(allocated < rounds, "a repeated untracked cap must not build warning text, allocated " + allocated);
    }
}
