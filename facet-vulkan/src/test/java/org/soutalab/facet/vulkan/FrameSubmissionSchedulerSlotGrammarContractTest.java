package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code facet.vulkan.frameSlots} resolves through the tree's numeric-knob
 * grammar: surrounding ASCII whitespace is ignored, so a padded
 * {@code " 2 "} is the slot count asked for instead of
 * {@code Integer.getInteger} silently resolving it to the default four.
 * Drives the pure production parse; the shipped default and the 1..4 clamp
 * are unchanged.
 */
class FrameSubmissionSchedulerSlotGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheCountAskedFor() {
        assertEquals(2, FrameSubmissionScheduler.resolveSlots(" 2 "));
        assertEquals(2, FrameSubmissionScheduler.resolveSlots("\t2\r\n"));
        assertEquals(1, FrameSubmissionScheduler.resolveSlots(" 1"));
        assertEquals(3, FrameSubmissionScheduler.resolveSlots("3 "));
    }

    @Test
    void canonicalValuesDecodeGrammarAndClampAreUnchanged() {
        assertEquals(1, FrameSubmissionScheduler.resolveSlots("1"));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots("4"));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots("9"));
        assertEquals(1, FrameSubmissionScheduler.resolveSlots("0"));
        assertEquals(1, FrameSubmissionScheduler.resolveSlots("-2"));
        assertEquals(2, FrameSubmissionScheduler.resolveSlots("0x2"));
        assertEquals(3, FrameSubmissionScheduler.resolveSlots("03"));
        assertEquals(2, FrameSubmissionScheduler.resolveSlots("+2"));
    }

    @Test
    void unsetAndUnrecognisedKeepTodaysDefaultFour() {
        assertEquals(4, FrameSubmissionScheduler.resolveSlots(null));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots(""));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots("   "));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots("garbage"));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots("\u20032"));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots("2\u001c"));
        assertEquals(4, FrameSubmissionScheduler.resolveSlots("9999999999"));
    }
}
