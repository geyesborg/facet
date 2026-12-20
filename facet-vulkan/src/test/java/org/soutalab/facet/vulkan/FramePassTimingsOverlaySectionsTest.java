package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code armorGlint}, {@code spiderEyes}, {@code entityGlowing} and
 * {@code item} world sections are depth counters the
 * {@link FramePassTimings#begin}/{@link FramePassTimings#end} name dispatch
 * drives, answerable with the timings off - the same rule the capture seat's
 * classification reads the other world sections by. The name must toggle its
 * own counter only, and the depth form must hold under nesting.
 */
class FramePassTimingsOverlaySectionsTest {

    @Test
    void eachNameTogglesOnlyItsOwnSection() {
        FramePassTimings.begin("armorGlint");
        try {
            assertTrue(FramePassTimings.armorGlintSectionActive());
            assertFalse(FramePassTimings.spiderEyesSectionActive());
            assertFalse(FramePassTimings.entitiesSectionActive());
        } finally {
            FramePassTimings.end("armorGlint");
        }
        assertFalse(FramePassTimings.armorGlintSectionActive());

        // spiderEyes shares the length-10 name bucket with armorGlint:
        // opening it must not touch the glint counter, and vice versa.
        FramePassTimings.begin("spiderEyes");
        try {
            assertTrue(FramePassTimings.spiderEyesSectionActive());
            assertFalse(FramePassTimings.armorGlintSectionActive());
        } finally {
            FramePassTimings.end("spiderEyes");
        }
        assertFalse(FramePassTimings.spiderEyesSectionActive());

        // entityGlowing shares the length-13 bucket with blockEntities and
        // wpWorldBorder: opening it must not touch either.
        FramePassTimings.begin("entityGlowing");
        try {
            assertTrue(FramePassTimings.entityGlowingSectionActive());
            assertFalse(FramePassTimings.blockEntitiesSectionActive());
            assertFalse(FramePassTimings.entitiesSectionActive());
        } finally {
            FramePassTimings.end("entityGlowing");
        }
        assertFalse(FramePassTimings.entityGlowingSectionActive());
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

    @Test
    void aLayerNestedInsideAGlintKeepsBothSectionsOpen() {
        // An eyes replay inside a surrounding glint drive keeps both counters
        // open until their own closes - the classification arm order (glint
        // first) is what decides, not an accidental early close.
        FramePassTimings.begin("armorGlint");
        FramePassTimings.begin("spiderEyes");
        try {
            assertTrue(FramePassTimings.armorGlintSectionActive());
            assertTrue(FramePassTimings.spiderEyesSectionActive());
        } finally {
            FramePassTimings.end("spiderEyes");
        }
        assertTrue(FramePassTimings.armorGlintSectionActive());
        assertFalse(FramePassTimings.spiderEyesSectionActive());
        FramePassTimings.end("armorGlint");
        assertFalse(FramePassTimings.armorGlintSectionActive());
    }

    @Test
    void anOverlayNestedInsideTheOutlinePassKeepsBothSectionsOpen() {
        // The outline entity loop can itself drive layer draws: nesting
        // entityGlowing around armorGlint must keep both open until their own
        // closes, so the classification arm order (glowing first) is what
        // decides, not an accidental early close.
        FramePassTimings.begin("entityGlowing");
        FramePassTimings.begin("armorGlint");
        try {
            assertTrue(FramePassTimings.entityGlowingSectionActive());
            assertTrue(FramePassTimings.armorGlintSectionActive());
        } finally {
            FramePassTimings.end("armorGlint");
        }
        assertTrue(FramePassTimings.entityGlowingSectionActive());
        assertFalse(FramePassTimings.armorGlintSectionActive());
        FramePassTimings.end("entityGlowing");
        assertFalse(FramePassTimings.entityGlowingSectionActive());

        // item shares the length-4 name bucket with hand: opening it must
        // not touch the hand counter, and vice versa.
        FramePassTimings.begin("item");
        try {
            assertTrue(FramePassTimings.itemSectionActive());
            assertFalse(FramePassTimings.handSectionActive());
        } finally {
            FramePassTimings.end("item");
        }
        assertFalse(FramePassTimings.itemSectionActive());
    }
}
