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
        assertArrayEquals(new int[]{0, 1, 2}, ProgramDirectives.parseDigits("012".toCharArray()));
        assertArrayEquals(new int[]{2, 0, 1}, ProgramDirectives.parseDigits("20120".toCharArray()));
        assertArrayEquals(new int[]{7}, ProgramDirectives.parseDigits("777".toCharArray()));
        assertArrayEquals(new int[]{9, 8, 7, 6, 5, 4, 3, 2, 1, 0},
                ProgramDirectives.parseDigits("98765432109876543210".toCharArray()));
    }

    @Test
    void emptyAndWhitespaceOnlyDirectivesAreEmpty() {
        assertArrayEquals(new int[0], ProgramDirectives.parseDigits("".toCharArray()));
        assertArrayEquals(new int[0], ProgramDirectives.parseDigits(" \t\r\n\u000B\f".toCharArray()));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits(" 0\t1\n".toCharArray()));
    }

    @Test
    void anUnusableCharacterRefusesTheWholeDirective() {
        assertNull(ProgramDirectives.parseDigits("0,1".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("0a1".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("-1".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("0\u0661".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("0\u20031".toCharArray()));
    }

    @Test
    void eachParseReturnsItsOwnArray() {
        int[] first = ProgramDirectives.parseDigits("01".toCharArray());
        first[0] = 9;
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("01".toCharArray()));
    }
}
