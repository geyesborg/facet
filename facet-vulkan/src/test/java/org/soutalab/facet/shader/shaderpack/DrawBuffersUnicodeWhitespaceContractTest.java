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
        assertNull(ProgramDirectives.parseDigits("0\u20031"));
        assertNull(ProgramDirectives.parseDigits("0\u30001"));
        assertNull(ProgramDirectives.parseDigits("0\u20281"));
    }

    @Test
    void unicodeAndControlSeparatorsMakeTheDirectiveUnusable() {
        assertNull(ProgramDirectives.parseDigits("0\u16801"));
        assertNull(ProgramDirectives.parseDigits("0\u001C1"));
        assertNull(ProgramDirectives.parseDigits("0\u00A01"));
    }

    @Test
    void canonicalAsciiWhitespaceIsUnchanged() {
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("0 1"));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("\t0\r\n1"));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("0\u000B\f1"));
        assertArrayEquals(new int[]{0, 1}, ProgramDirectives.parseDigits("01"));
    }
}
