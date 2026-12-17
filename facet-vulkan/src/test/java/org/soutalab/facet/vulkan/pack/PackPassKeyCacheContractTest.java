package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contract for the #1822 pass/compute key caches in {@link PackFrameExecutor}:
 * the baked keys must equal exactly the strings the old per-call
 * concatenation built ("pass:" / "compute:" + name), repeated lookups must
 * return the identical String instance (the caches exist so per-frame
 * callers reuse one instance), and the two caches stay independent for the
 * same pass name. Executes the production helpers; no device is used.
 */
class PackPassKeyCacheContractTest {

    @Test
    void keysMatchConcatenatedFormAndAreIdentityStable() {
        assertEquals("pass:begin", PackFrameExecutor.passKey("begin"));
        assertEquals("compute:begin", PackFrameExecutor.computeKey("begin"));
        assertSame(PackFrameExecutor.passKey("composite"),
                PackFrameExecutor.passKey("composite"));
        assertSame(PackFrameExecutor.computeKey("composite"),
                PackFrameExecutor.computeKey("composite"));
    }

    @Test
    void passAndComputeCachesAreIndependent() {
        assertEquals("pass:shadowcomp", PackFrameExecutor.passKey("shadowcomp"));
        assertEquals("compute:shadowcomp", PackFrameExecutor.computeKey("shadowcomp"));
        assertNotSame(PackFrameExecutor.passKey("shadowcomp"),
                PackFrameExecutor.computeKey("shadowcomp"));
    }

    @Test
    void distinctNamesBakeDistinctKeys() {
        assertEquals("pass:prepare", PackFrameExecutor.passKey("prepare"));
        assertEquals("pass:deferred", PackFrameExecutor.passKey("deferred"));
        assertNotSame(PackFrameExecutor.passKey("prepare"),
                PackFrameExecutor.passKey("deferred"));
    }
}
