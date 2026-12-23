package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A {@code #if} integer literal evaluates in its written radix: the
 * literal parser validated hex/octal but returned the digit string,
 * which the caller re-parsed in decimal, so {@code 0x10} threw out of
 * the whole transform and {@code 010} silently evaluated as 10.
 * Unicode-digit spellings refuse as malformed instead of landing as
 * the canonical value through {@code Character.digit}.
 */
class GlslConditionalRadixLiteralContractTest {

    private static long value(String expression) {
        return CompatShaderTransformer.conditionalExpressionValue(expression, Map.of(), 330);
    }

    @Test
    void hexAndOctalLiteralsEvaluateInTheirRadix() {
        assertEquals(16, value("0x10"));
        assertEquals(31, value("0X1f"));
        assertEquals(31, value("0x1Full"));
        assertEquals(8, value("010"));
        assertEquals(511, value("0777"));
        assertEquals(1, value("010 == 8"));
        assertEquals(1, value("0x10 > 15"));
        assertEquals(0, value("010 == 10"));
    }

    @Test
    void decimalSpellingsAreUnchanged() {
        assertEquals(42, value("42"));
        assertEquals(42, value("42u"));
        assertEquals(10, value("10l"));
        assertEquals(1000, value("1'000"));
        assertEquals(0, value("0"));
        assertEquals(0, value("00"));
        assertEquals(0, value("0u"));
    }

    @Test
    void malformedLiteralsStillRefuse() {
        assertThrows(IllegalArgumentException.class, () -> value("08"));
        assertThrows(IllegalArgumentException.class, () -> value("0x"));
        assertThrows(IllegalArgumentException.class, () -> value("0xg"));
        assertThrows(IllegalArgumentException.class, () -> value("1u2"));
    }

    @Test
    void unicodeDigitLiteralsRefuseInsteadOfLandingCanonical() {
        assertThrows(IllegalArgumentException.class, () -> value("\u0661"));
        assertThrows(IllegalArgumentException.class, () -> value("\uff11\uff12"));
        assertThrows(IllegalArgumentException.class, () -> value("1\u0661"));
        assertThrows(IllegalArgumentException.class, () -> value("0x\u0661f"));
    }
}
