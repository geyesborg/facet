package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Numeric literals write ASCII digits only, like the ASCII whitespace
 * between tokens. {@code Character.isDigit}/{@code Character.digit}
 * also accept Arabic-Indic, fullwidth and other Unicode digits, and
 * {@code Long.parseLong}/{@code parseUnsignedLong} decode them, so a
 * Unicode-digit integer or hex literal compiled as the canonical value
 * instead of refusing. Digits inside a string literal are content and
 * stay.
 */
class ClsExpressionUnicodeDigitContractTest {

    private static Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(),
                (name, arguments) -> {
                    throw new IllegalArgumentException(name);
                });
    }

    @Test
    void unicodeDigitLiteralsRefuse() {
        assertThrows(IllegalArgumentException.class, () -> evaluate("\u0661\u0662\u0663"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1\u06623"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("\uff11\uff12"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("\u0661_2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("0x\uff26\uff26"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("0x\u0661\u0660"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1.\u0665"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1e\u0665"));
        assertThrows(IllegalArgumentException.class, () -> evaluate(".\u0665"));
    }

    @Test
    void canonicalAsciiLiteralsAreUnchanged() {
        assertEquals(123L, evaluate("123"));
        assertEquals(1000L, evaluate("1_000"));
        assertEquals(255L, evaluate("0xFF"));
        assertEquals(255L, evaluate("0xff"));
        assertEquals(1.5, evaluate("1.5"));
        assertEquals(0.5, evaluate(".5"));
        assertEquals(100.0, evaluate("1e2"));
        assertEquals("\u0661\u0662\u0663", evaluate("'\u0661\u0662\u0663'"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("0x"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1e"));
    }
}
