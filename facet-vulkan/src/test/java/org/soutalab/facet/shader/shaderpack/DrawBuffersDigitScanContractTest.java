package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * DRAWBUFFERS digits are scanned into a plain array (as RENDERTARGETS
 * already is) instead of a boxed set plus a stream: order, dedupe,
 * whitespace and refusal behaviour must stay exactly as they were.
 */
class DrawBuffersDigitScanContractTest {

    @Test
    void digitsKeepFirstOccurrenceOrderAndDedupe() {
        assertArrayEquals(new int[]{0, 1, 2}, ProgramDirectives.parseDigits("012"));
        assertArrayEquals(new int[]{2, 0, 1}, ProgramDirectives.parseDigits("20120"));
        assertArrayEquals(new int[]{7}, ProgramDirectives.parseDigits("777"));
        assertArrayEquals(new int[]{9, 8, 7, 6, 5, 4, 3, 2, 1, 0},
                ProgramDirectives.parseDigits("98765432109876543210"));
    }

    @Test
    void emptyAndWhitespaceOnlyDirectivesAreEmpty() {
        assertArrayEquals(new int[0], ProgramDirectives.parseDigits(""));
        assertArrayEquals(new int[0], ProgramDirectives.parseDigits(" \t\r\n\u000B\f"));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits(" 0\t1\n"));
    }

    @Test
    void anUnusableCharacterRefusesTheWholeDirective() {
        assertNull(ProgramDirectives.parseDigits("0,1"));
        assertNull(ProgramDirectives.parseDigits("0a1"));
        assertNull(ProgramDirectives.parseDigits("-1"));
        assertNull(ProgramDirectives.parseDigits("0\u0661"));
        assertNull(ProgramDirectives.parseDigits("0\u20031"));
    }

    @Test
    void eachParseReturnsItsOwnArray() {
        int[] first = ProgramDirectives.parseDigits("01");
        first[0] = 9;
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("01"));
    }
}
