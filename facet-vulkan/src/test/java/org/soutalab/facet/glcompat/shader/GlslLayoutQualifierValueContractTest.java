package org.soutalab.facet.glcompat.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A {@code layout(location = ...)} / {@code layout(binding = ...)}
 * constant is a GLSL integer literal, which may be written in hex
 * ({@code 0x2}), octal ({@code 010} is 8) or with a {@code u} suffix
 * ({@code 2u}). Bare {@code Integer.parseInt} refused the hex and
 * suffixed spellings - so an explicit location never raised the
 * auto-assignment floor for unlocated VS inputs and a readonly image
 * lost its binding in the separate-texture rewrite - and read octal
 * as decimal.
 */
class GlslLayoutQualifierValueContractTest {

    private static int value(String text) {
        return GlslVulkanPreprocess.layoutQualifierValue(text);
    }

    @Test
    void hexOctalAndSuffixedLiteralsReadInTheirRadix() {
        assertEquals(2, value("0x2"));
        assertEquals(31, value("0X1f"));
        assertEquals(0, value("0x0"));
        assertEquals(8, value("010"));
        assertEquals(511, value("0777"));
        assertEquals(2, value("2u"));
        assertEquals(2, value("2U"));
        assertEquals(0, value("0u"));
        assertEquals(2, value("0x2u"));
        assertEquals(8, value("010u"));
        assertEquals(2, value("+0x2"));
    }

    @Test
    void decimalSpellingsAreUnchanged() {
        assertEquals(0, value("0"));
        assertEquals(2, value("2"));
        assertEquals(15, value("15"));
        assertEquals(2, value("+2"));
        assertEquals(0, value("-0"));
        assertEquals(0, value("00"));
        assertEquals(Integer.MAX_VALUE, value("2147483647"));
        assertEquals(Integer.MAX_VALUE, value("0x7fffffff"));
    }

    @Test
    void nonLiteralsStillRefuse() {
        assertEquals(-1, value("-1"));
        assertEquals(-1, value("-0x1"));
        assertEquals(-1, value("2147483648"));
        assertEquals(-1, value("0x80000000"));
        assertEquals(-1, value("99999999999999999999"));
        assertEquals(-1, value("LOC"));
        assertEquals(-1, value("1+1"));
        assertEquals(-1, value("(2)"));
        assertEquals(-1, value(""));
        assertEquals(-1, value("+"));
        assertEquals(-1, value("u"));
        assertEquals(-1, value("0x"));
        assertEquals(-1, value("0xg"));
        assertEquals(-1, value("2l"));
        assertEquals(-1, value("1_0"));
        assertEquals(-1, value("0b10"));
    }

    @Test
    void invalidOctalAndUnicodeDigitsRefuse() {
        // 08/09 are not GLSL integer literals; parseInt landed them as 8/9.
        assertEquals(-1, value("08"));
        assertEquals(-1, value("09"));
        // Character.digit would land Arabic-Indic digits as canonical.
        assertEquals(-1, value("\u0661\u0662"));
    }
}
