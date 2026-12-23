package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code facet.vulkan.pipelinedMinEntries} resolves through the tree's
 * numeric-knob grammar: surrounding ASCII whitespace is ignored, so a padded
 * {@code " 16 "} is the offload threshold asked for instead of
 * {@code Integer.getInteger} silently resolving it to the default 8.
 * Drives the pure production parse; the shipped default and the floor of 1
 * are unchanged.
 */
class PipelinedMinEntriesGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheThresholdAskedFor() {
        assertEquals(16, PipelinedRenderThread.resolveMinOffloadEntries(" 16 "));
        assertEquals(16, PipelinedRenderThread.resolveMinOffloadEntries("\t16\r\n"));
        assertEquals(2, PipelinedRenderThread.resolveMinOffloadEntries(" 2"));
        assertEquals(64, PipelinedRenderThread.resolveMinOffloadEntries("64 "));
    }

    @Test
    void canonicalValuesDecodeGrammarAndFloorAreUnchanged() {
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries("8"));
        assertEquals(1, PipelinedRenderThread.resolveMinOffloadEntries("1"));
        assertEquals(1, PipelinedRenderThread.resolveMinOffloadEntries("0"));
        assertEquals(1, PipelinedRenderThread.resolveMinOffloadEntries("-4"));
        assertEquals(16, PipelinedRenderThread.resolveMinOffloadEntries("0x10"));
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries("010"));
        assertEquals(12, PipelinedRenderThread.resolveMinOffloadEntries("+12"));
    }

    @Test
    void unsetAndUnrecognisedKeepTodaysDefaultEight() {
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries(null));
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries(""));
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries("   "));
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries("garbage"));
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries("\u200316"));
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries("16\u001c"));
        assertEquals(8, PipelinedRenderThread.resolveMinOffloadEntries("9999999999"));
    }
}
