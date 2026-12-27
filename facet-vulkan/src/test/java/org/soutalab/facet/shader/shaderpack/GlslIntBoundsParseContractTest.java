package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * {@code parseGlslInt} reads the literal from bounds in the caller's
 * string instead of cutting a substring copy for the trim, another
 * for the sign and a third for the {@code 0x} prefix. Padded, signed
 * and prefixed spellings parse to the same values as before, and
 * every refusal (empty, sign or prefix alone, invalid octal, double
 * sign, non-ASCII digit, out of int or long range) still refuses.
 */
class GlslIntBoundsParseContractTest {

    @Test
    void paddedSignedAndPrefixedSpellingsParseAsBefore() {
        assertEquals(2048, ConstDirectiveParser.parseGlslInt("2048"));
        assertEquals(2048, ConstDirectiveParser.parseGlslInt("  2048\t"));
        assertEquals(-2048, ConstDirectiveParser.parseGlslInt("\t-2048 "));
        assertEquals(7, ConstDirectiveParser.parseGlslInt(" +7 "));
        assertEquals(2048, ConstDirectiveParser.parseGlslInt("0x800"));
        assertEquals(-2048, ConstDirectiveParser.parseGlslInt(" -0X800 "));
        assertEquals(255, ConstDirectiveParser.parseGlslInt("+0xff"));
        assertEquals(8, ConstDirectiveParser.parseGlslInt(" 010 "));
        assertEquals(-8, ConstDirectiveParser.parseGlslInt("-010"));
        assertEquals(0, ConstDirectiveParser.parseGlslInt("0"));
        assertEquals(0, ConstDirectiveParser.parseGlslInt(" 00 "));
        assertEquals(0, ConstDirectiveParser.parseGlslInt("-0x0"));
        assertEquals(Integer.MAX_VALUE, ConstDirectiveParser.parseGlslInt("2147483647"));
        assertEquals(Integer.MIN_VALUE, ConstDirectiveParser.parseGlslInt(" -2147483648 "));
        assertEquals(Integer.MAX_VALUE, ConstDirectiveParser.parseGlslInt("0x7fffffff"));
        assertEquals(Integer.MIN_VALUE, ConstDirectiveParser.parseGlslInt("-0x80000000"));
    }

    @Test
    void emptySignAndPrefixAloneAreRefused() {
        for (String text : new String[] {
                "", "   ", "+", "-", " + ", "0x", "0X", "-0x", "+0X", " 0x " }) {
            assertThrows(NumberFormatException.class,
                    () -> ConstDirectiveParser.parseGlslInt(text), text);
        }
    }

    @Test
    void invalidSpellingsAreStillRefused() {
        for (String text : new String[] {
                "08", "09", "++1", "+-1", "--1", "0x+1", "0x-1", "12u",
                "1 2", "0x1g", "1.0", "\u0661\u0662", "0x\u0661",
                "\u00a012", "12\u00a0" }) {
            assertThrows(NumberFormatException.class,
                    () -> ConstDirectiveParser.parseGlslInt(text), text);
        }
    }

    @Test
    void outOfRangeSpellingsAreStillRefused() {
        for (String text : new String[] {
                "2147483648", "-2147483649", "0x80000000", "-0x80000001",
                "99999999999999999999999999", "0xfffffffffffffffff",
                "0777777777777777777777777" }) {
            assertThrows(NumberFormatException.class,
                    () -> ConstDirectiveParser.parseGlslInt(text), text);
        }
    }
}
