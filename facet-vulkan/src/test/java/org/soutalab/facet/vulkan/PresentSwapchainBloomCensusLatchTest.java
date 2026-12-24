package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.DebugProps;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The borrow census's arming switch is latched (perf seat 41 under #1822):
 * {@code facet$ensureBorrowedFrameImage} consults it on every borrow decision
 * on the render path, so the launch-time {@code -Dfacet.debug.bloomCensus}
 * value must resolve once into a static-final latch instead of a synchronized
 * {@code System.getProperty} lookup plus the switch parse per call, flag off
 * and line budget spent included. Same shape as
 * {@code BloomContentCensus.ENABLED}, whose sibling census seat was latched
 * in #4767/#4768 while this borrow-side seat kept re-reading.
 */
class PresentSwapchainBloomCensusLatchTest {

    @Test
    void bloomCensusArmingIsLatchedOnceNotReReadPerBorrowDecision() throws Exception {
        Field latch = PresentSwapchain.class.getDeclaredField("BLOOM_CENSUS_ARMED");
        int modifiers = latch.getModifiers();
        assertTrue(Modifier.isStatic(modifiers), "BLOOM_CENSUS_ARMED must be static");
        assertTrue(Modifier.isFinal(modifiers), "BLOOM_CENSUS_ARMED must be final");
        latch.setAccessible(true);
        // The latch holds exactly the answer the old per-call read resolved:
        // the property is a launch-time -D switch, so nothing in a run can
        // legitimately change it between class init and a borrow decision.
        assertEquals(DebugProps.bool("facet.debug.bloomCensus"), latch.getBoolean(null),
                "the latch must hold the arming value DebugProps resolves for the switch");
    }
}
