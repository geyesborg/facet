package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Number literals parse from their bounds in the source when no
 * underscore needs stripping, instead of copying the literal out with
 * a substring and rescanning it. Every ruling of the copy-based parse
 * is kept: underscore forms still strip, floating forms still land as
 * doubles, and overflow/empty refusals keep their exact messages.
 */
class ClsExpressionNumberLiteralBoundsContractTest {

    private static Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(),
                (name, arguments) -> List.copyOf(arguments));
    }

    @Test
    void plainIntegersLand() {
        assertEquals(0L, evaluate("0"));
        assertEquals(123L, evaluate("123"));
        assertEquals(7L, evaluate("007"));
        assertEquals(124L, evaluate("123+1"));
        assertEquals(Long.MAX_VALUE, evaluate("9223372036854775807"));
    }

    @Test
    void underscoreIntegersStillStrip() {
        assertEquals(1000L, evaluate("1_000"));
        assertEquals(1000L, evaluate("1__000"));
        assertEquals(1000L, evaluate("1000_"));
        assertEquals(Long.MAX_VALUE, evaluate("9_223_372_036_854_775_807"));
    }

    @Test
    void hexLiteralsLand() {
        assertEquals(255L, evaluate("0xFF"));
        assertEquals(255L, evaluate("0Xff"));
        assertEquals(0L, evaluate("0x0"));
        assertEquals(-1L, evaluate("0xFFFFFFFFFFFFFFFF"));
        assertEquals(255L, evaluate("0x_FF"));
        assertEquals(255L, evaluate("0xF_F"));
        assertEquals(256L, evaluate("0xFF+1"));
    }

    @Test
    void floatingLiteralsStillLandAsDoubles() {
        assertEquals(5.5, evaluate("5.5"));
        assertEquals(0.5, evaluate(".5"));
        assertEquals(5.0, evaluate("5."));
        assertEquals(1000.0, evaluate("1e3"));
        assertEquals(1000.0, evaluate("1E+3"));
        assertEquals(0.001, evaluate("1e-3"));
        assertEquals(1000.0, evaluate("1_000.0"));
        assertEquals(1000.0, evaluate("1_0e2"));
        assertEquals(5.0, evaluate("5.e0"));
    }

    @Test
    void overflowRefusalsKeepTheirMessages() {
        NumberFormatException decimal = assertThrows(NumberFormatException.class,
                () -> evaluate("9223372036854775808"));
        assertEquals("For input string: \"9223372036854775808\"", decimal.getMessage());
        NumberFormatException decimalUnderscore = assertThrows(NumberFormatException.class,
                () -> evaluate("9_223_372_036_854_775_808"));
        assertEquals("For input string: \"9223372036854775808\"",
                decimalUnderscore.getMessage());
        NumberFormatException hex = assertThrows(NumberFormatException.class,
                () -> evaluate("0xFFFFFFFFFFFFFFFFFF"));
        assertEquals("String value FFFFFFFFFFFFFFFFFF exceeds range of unsigned long.",
                hex.getMessage());
        NumberFormatException hexUnderscore = assertThrows(NumberFormatException.class,
                () -> evaluate("0xFF_FFFFFFFFFFFFFFFF"));
        assertEquals("String value FFFFFFFFFFFFFFFFFF exceeds range of unsigned long.",
                hexUnderscore.getMessage());
    }

    @Test
    void emptyHexStillRefuses() {
        NumberFormatException empty = assertThrows(NumberFormatException.class,
                () -> evaluate("0x"));
        assertEquals("For input string: \"\" under radix 16", empty.getMessage());
        assertThrows(NumberFormatException.class, () -> evaluate("0x_"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("0x+1"));
    }
}
