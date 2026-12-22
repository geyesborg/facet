package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * DRAWBUFFERS digits are ASCII-only, but {@code parseDigits} skipped
 * {@code Character.isWhitespace}, so a Unicode space landed as plain
 * spacing instead of making the directive unusable like any other
 * unusable character. Canonical ASCII spacing (including VT/FF) is
 * unchanged.
 */
class DrawBuffersUnicodeWhitespaceContractTest {

    @Test
    void unicodeSpacesMakeTheDirectiveUnusable() {
        assertNull(ProgramDirectives.parseDigits("0\u20031".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("0\u30001".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("0\u20281".toCharArray()));
    }

    @Test
    void unicodeAndControlSeparatorsMakeTheDirectiveUnusable() {
        assertNull(ProgramDirectives.parseDigits("0\u16801".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("0\u001C1".toCharArray()));
        assertNull(ProgramDirectives.parseDigits("0\u00A01".toCharArray()));
    }

    @Test
    void canonicalAsciiWhitespaceIsUnchanged() {
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("0 1".toCharArray()));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("\t0\r\n1".toCharArray()));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("0\u000B\f1".toCharArray()));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("01".toCharArray()));
    }
}
