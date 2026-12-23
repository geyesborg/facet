package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The frame open's switch-latch fingerprint must judge the master switch
 * with the same grammar {@code HarnessConfig.enabled()} does. The
 * fingerprint used to gate legacy-spelling re-resolution on its own
 * {@code "true".equalsIgnoreCase(master)} spelling, so under a master
 * armed as {@code =1} or a padded {@code " true "} the harness was on
 * but a legacy spelling set after the latch was taken never re-resolved
 * - the instrument stayed dark with no sign why. The master value is
 * held unchanged across each legacy change below, so only the
 * fingerprint gate can be what honours it.
 */
class FramePassTimingsMasterGrammarLatchTest {

    @Test
    void aLegacySpellingSetUnderAOneArmedMasterIsHonouredAtTheNextFrameOpen() {
        String previousSplit = System.getProperty("facet.vulkan.passSplit");
        String previousMaster = System.getProperty("facet.validation");
        try {
            System.clearProperty("facet.vulkan.passSplit");
            System.setProperty("facet.validation", "1");
            FramePassTimings.beginFrame();
            FramePassTimings.endFrame();
            assertFalse(FramePassTimings.enabled());

            System.setProperty("facet.vulkan.passSplit", "true");
            FramePassTimings.beginFrame();
            assertTrue(FramePassTimings.enabled(),
                    "a legacy spelling set under a =1 master must re-resolve at the next frame open");
            FramePassTimings.endFrame();

            System.clearProperty("facet.vulkan.passSplit");
            FramePassTimings.beginFrame();
            assertFalse(FramePassTimings.enabled(),
                    "a legacy spelling cleared under a =1 master must re-resolve at the next frame open");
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
    void aLegacySpellingSetUnderAPaddedMasterIsHonouredAtTheNextFrameOpen() {
        String previousSplit = System.getProperty("facet.vulkan.passSplit");
        String previousMaster = System.getProperty("facet.validation");
        try {
            System.clearProperty("facet.vulkan.passSplit");
            System.setProperty("facet.validation", " true ");
            FramePassTimings.beginFrame();
            FramePassTimings.endFrame();
            assertFalse(FramePassTimings.enabled());

            System.setProperty("facet.vulkan.passSplit", "true");
            FramePassTimings.beginFrame();
            assertTrue(FramePassTimings.enabled(),
                    "a legacy spelling set under a padded master must re-resolve at the next frame open");
            FramePassTimings.endFrame();
        } finally {
            restore("facet.vulkan.passSplit", previousSplit);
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
