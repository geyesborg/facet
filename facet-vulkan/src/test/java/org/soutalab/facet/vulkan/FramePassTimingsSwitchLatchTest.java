package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The frame open's switch resolution is latched on its inputs (PERF-SCOUT6 F-2a, 2026-12-07):
 * an unchanged frame pays only the input fingerprint, and any input change - a harness
 * property set after an early class touch, a spelling cleared again, a settings override
 * pushed or withdrawn - is honoured at the very next frame open, exactly as the former
 * unconditional per-frame re-resolution honoured it.
 */
class FramePassTimingsSwitchLatchTest {

    @Test
    void aPropertySetAfterTheClassTouchIsHonouredAtTheNextFrameOpen() {
        String previousSplit = System.getProperty("facet.vulkan.passSplit");
        String previousMaster = System.getProperty("facet.validation");
        try {
            // The early touch: a frame open with no harness configuration in place.
            FramePassTimings.beginFrame();
            FramePassTimings.endFrame();
            assertFalse(FramePassTimings.enabled());

            System.setProperty("facet.vulkan.passSplit", "true");
            System.setProperty("facet.validation", "true");
            FramePassTimings.beginFrame();
            assertTrue(FramePassTimings.enabled(),
                    "a property set between frame opens must re-resolve at the next one");
            FramePassTimings.endFrame();

            System.clearProperty("facet.vulkan.passSplit");
            System.clearProperty("facet.validation");
            FramePassTimings.beginFrame();
            assertFalse(FramePassTimings.enabled(),
                    "a property cleared between frame opens must re-resolve at the next one");
            FramePassTimings.endFrame();
        } finally {
            restore("facet.vulkan.passSplit", previousSplit);
            restore("facet.validation", previousMaster);
            // Leave the latch holding the restored inputs, not this test's.
            FramePassTimings.beginFrame();
            FramePassTimings.endFrame();
        }
    }

    @Test
    void aSettingsOverridePushIsHonouredAtTheNextFrameOpen() {
        String previousMaster = System.getProperty("facet.validation");
        try {
            System.clearProperty("facet.validation");
            FramePassTimings.setPassSplitOverride(Boolean.TRUE);
            FramePassTimings.beginFrame();
            assertTrue(FramePassTimings.enabled(),
                    "an override push must re-resolve at the next frame open");
            FramePassTimings.endFrame();

            FramePassTimings.setPassSplitOverride(null);
            FramePassTimings.beginFrame();
            assertFalse(FramePassTimings.enabled(),
                    "withdrawing the override must re-resolve at the next frame open");
            FramePassTimings.endFrame();
        } finally {
            FramePassTimings.setPassSplitOverride(null);
            restore("facet.validation", previousMaster);
            FramePassTimings.beginFrame();
            FramePassTimings.endFrame();
        }
    }

    private static void restore(String name, String previous) {
        if (previous == null) System.clearProperty(name);
        else System.setProperty(name, previous);
    }
}
