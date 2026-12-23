package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * An integer value is plain digits with an optional {@code -}. A
 * leading {@code +} or non-ASCII digits (Arabic-Indic, fullwidth,
 * mixed) are garbled spellings and fall back, instead of landing as
 * the canonical value through {@link Integer#parseInt}'s sign and
 * Unicode-digit handling.
 */
class McPatcherPropertiesSignedUnicodeDigitIntContractTest {

    @Test
    void signedAndUnicodeDigitIntegersFallBack() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=+5\nb=\u0665\nc=\uFF15\nd=1\u0665\ne=-\u0665\nf=+\u0665\n");

        assertEquals(-1, p.getInt("a", -1));
        assertEquals(-1, p.getInt("b", -1));
        assertEquals(-1, p.getInt("c", -1));
        assertEquals(-1, p.getInt("d", -1));
        assertEquals(-1, p.getInt("e", -1));
        assertEquals(-1, p.getInt("f", -1));
    }

    @Test
    void plainIntegersAndOverflowAreUnchanged() {
        McPatcherProperties p = McPatcherProperties.parse(
                "a=5\nb=05\nc=-3\nd=-0\ne=0\nf=2147483648\ng=-\nh=\ni=5x\n");

        assertEquals(5, p.getInt("a", -1));
        assertEquals(5, p.getInt("b", -1));
        assertEquals(-3, p.getInt("c", -1));
        assertEquals(0, p.getInt("d", -1));
        assertEquals(0, p.getInt("e", -1));
        assertEquals(-1, p.getInt("f", -1));
        assertEquals(-1, p.getInt("g", -1));
        assertEquals(-1, p.getInt("h", -1));
        assertEquals(-1, p.getInt("i", -1));
        assertEquals(-1, p.getInt("missing", -1));
    }
}
