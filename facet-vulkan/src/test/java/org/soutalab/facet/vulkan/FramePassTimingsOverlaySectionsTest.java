package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code armorGlint} world section is a depth counter the
 * {@link FramePassTimings#begin}/{@link FramePassTimings#end} name dispatch
 * drives, answerable with the timings off - the same rule the capture seat's
 * classification reads the other world sections by. The name must toggle its
 * own counter only, and the depth form must hold under nesting.
 */
class FramePassTimingsOverlaySectionsTest {

    @Test
    void theGlintNameTogglesOnlyItsOwnSection() {
        FramePassTimings.begin("armorGlint");
        try {
            assertTrue(FramePassTimings.armorGlintSectionActive());
            assertFalse(FramePassTimings.entitiesSectionActive());
        } finally {
            FramePassTimings.end("armorGlint");
        }
        assertFalse(FramePassTimings.armorGlintSectionActive());
    }

    @Test
    void nestedGlintBracketsHoldUntilBalanced() {
        // renderEnchantedGlint can nest (a glint draw inside an enclosing
        // glint drive - both guards call begin/end on the same name), so the
        // counter must stay open until the second close.
        FramePassTimings.begin("armorGlint");
        FramePassTimings.begin("armorGlint");
        FramePassTimings.end("armorGlint");
        try {
            assertTrue(FramePassTimings.armorGlintSectionActive());
        } finally {
            FramePassTimings.end("armorGlint");
        }
        assertFalse(FramePassTimings.armorGlintSectionActive());
    }
}
