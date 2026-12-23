package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The C-03 main-target dump's sizing keys
 * ({@code facet.debug.c03MainTargetDumpStart} / {@code Every} / {@code Count})
 * resolve through the tree's numeric-knob grammar: surrounding ASCII
 * whitespace is ignored, so a padded {@code " 64 "} is the dump count asked
 * for instead of {@code Integer.getInteger} silently resolving it to the
 * default 8. Drives the pure production parse; each key's shipped default
 * is unchanged and no clamping is added.
 */
class Lane2ImmediateRecorderC03DumpSizingGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheSizingAskedFor() {
        assertEquals(64, Lane2ImmediateRecorder.c03DumpSizing(" 64 ", 8));
        assertEquals(2, Lane2ImmediateRecorder.c03DumpSizing("\t2\r\n", 5));
        assertEquals(1, Lane2ImmediateRecorder.c03DumpSizing(" 1", 10));
        assertEquals(300, Lane2ImmediateRecorder.c03DumpSizing("300 ", 10));
    }

    @Test
    void canonicalValuesAndDecodeGrammarAreUnchanged() {
        assertEquals(10, Lane2ImmediateRecorder.c03DumpSizing("10", 10));
        assertEquals(5, Lane2ImmediateRecorder.c03DumpSizing("5", 5));
        assertEquals(0, Lane2ImmediateRecorder.c03DumpSizing("0", 5));
        assertEquals(-3, Lane2ImmediateRecorder.c03DumpSizing("-3", 5));
        assertEquals(16, Lane2ImmediateRecorder.c03DumpSizing("0x10", 8));
        assertEquals(8, Lane2ImmediateRecorder.c03DumpSizing("010", 8));
        assertEquals(12, Lane2ImmediateRecorder.c03DumpSizing("+12", 8));
    }

    @Test
    void unsetAndUnrecognisedKeepEachKeysDefault() {
        assertEquals(10, Lane2ImmediateRecorder.c03DumpSizing(null, 10));
        assertEquals(5, Lane2ImmediateRecorder.c03DumpSizing("", 5));
        assertEquals(8, Lane2ImmediateRecorder.c03DumpSizing("   ", 8));
        assertEquals(8, Lane2ImmediateRecorder.c03DumpSizing("garbage", 8));
        assertEquals(10, Lane2ImmediateRecorder.c03DumpSizing("\u20035", 10));
        assertEquals(5, Lane2ImmediateRecorder.c03DumpSizing("1\u001c", 5));
        assertEquals(8, Lane2ImmediateRecorder.c03DumpSizing("9999999999", 8));
    }
}
