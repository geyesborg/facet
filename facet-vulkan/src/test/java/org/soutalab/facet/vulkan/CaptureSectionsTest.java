package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The section depth state moved out of {@link FramePassTimings} into
 * {@link CaptureSections} (#2612) with no behaviour change: nesting holds
 * until balanced, an unbalanced close floors at zero, the gui flag keeps
 * its identity-open / equals-close asymmetry, diagnostic-only brackets
 * (classify=false) never touch a world section, and the
 * {@code FramePassTimings} delegates read the same registry.
 */
class CaptureSectionsTest {

    @Test
    void worldSectionsNestAndFloorAtZero() {
        CaptureSections.noteBracketBegin("hand", true);
        CaptureSections.noteBracketBegin("hand", true);
        CaptureSections.noteBracketEnd("hand", true);
        try {
            assertTrue(CaptureSections.handSectionActive());
            assertTrue(FramePassTimings.handSectionActive());
            assertFalse(CaptureSections.itemSectionActive());
        } finally {
            CaptureSections.noteBracketEnd("hand", true);
        }
        assertFalse(CaptureSections.handSectionActive());
        // Unbalanced close is a no-op, not a negative depth.
        CaptureSections.noteBracketEnd("hand", true);
        CaptureSections.noteBracketBegin("hand", true);
        try {
            assertTrue(CaptureSections.handSectionActive());
        } finally {
            CaptureSections.noteBracketEnd("hand", true);
        }
    }

    @Test
    void particlesLitSharesTheParticlesDepth() {
        CaptureSections.noteBracketBegin("particlesLit", true);
        try {
            assertTrue(CaptureSections.particlesSectionActive());
        } finally {
            CaptureSections.noteBracketEnd("particles", true);
        }
        assertFalse(CaptureSections.particlesSectionActive());
    }

    @Test
    void guiOpensByIdentityAndClosesByEquals() {
        // A non-interned "gui" does not open the flag (begin is identity-only).
        CaptureSections.noteBracketBegin(new String("gui"), true);
        assertFalse(CaptureSections.guiSectionActive());
        CaptureSections.noteBracketBegin("gui", true);
        try {
            assertTrue(CaptureSections.guiSectionActive());
            assertTrue(CaptureSections.uiSectionActive());
        } finally {
            // ...but a non-interned "gui" does close it (end falls back to equals).
            CaptureSections.noteBracketEnd(new String("gui"), true);
        }
        assertFalse(CaptureSections.guiSectionActive());
    }

    @Test
    void screenDepthNests() {
        CaptureSections.noteBracketBegin("screen", true);
        CaptureSections.noteBracketBegin("screen", true);
        CaptureSections.noteBracketEnd("screen", true);
        try {
            assertTrue(CaptureSections.screenSectionActive());
            assertTrue(CaptureSections.uiSectionActive());
        } finally {
            CaptureSections.noteBracketEnd("screen", true);
        }
        assertFalse(CaptureSections.screenSectionActive());
    }

    @Test
    void unclassifiedBracketsTouchNoWorldSection() {
        CaptureSections.noteBracketBegin("sky", false);
        try {
            assertFalse(CaptureSections.skySectionActive());
        } finally {
            CaptureSections.noteBracketEnd("sky", false);
        }
    }

    @Test
    void skySubStageKeepsLatestOpenedPrecedence() {
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, CaptureSections.skySubStage());
        CaptureSections.noteBracketBegin("skySun", true);
        CaptureSections.noteBracketBegin("skyStars", true);
        try {
            assertEquals(Lane2CaptureLedger.SkySubStage.STARS, CaptureSections.skySubStage());
            assertEquals(Lane2CaptureLedger.SkySubStage.STARS, FramePassTimings.skySubStage());
        } finally {
            CaptureSections.noteBracketEnd("skyStars", true);
            CaptureSections.noteBracketEnd("skySun", true);
        }
        assertEquals(Lane2CaptureLedger.SkySubStage.NONE, CaptureSections.skySubStage());
    }
}
