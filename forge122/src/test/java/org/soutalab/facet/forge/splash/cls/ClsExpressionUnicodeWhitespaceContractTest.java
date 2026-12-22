package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Unicode or separator padding between splash expression tokens refuses,
 * instead of {@code Character.isWhitespace} skipping it so a padded
 * expression compiles as canonical. Padding inside a string literal is
 * content, not token padding, and stays.
 */
class ClsExpressionUnicodeWhitespaceContractTest {

    private static Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(),
                (name, arguments) -> {
                    throw new IllegalArgumentException(name);
                });
    }

    @Test
    void unicodeAndSeparatorPaddedExpressionsRefuse() {
        assertThrows(IllegalArgumentException.class, () -> evaluate("\u20031+2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1\u2003+2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1+2\u2003"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("\u001c1+2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1+\u001d2"));
    }

    @Test
    void canonicalAsciiPaddedAndStringLiteralFormsAreUnchanged() {
        assertEquals(3L, evaluate("1+2"));
        assertEquals(3L, evaluate(" 1 + 2 "));
        assertEquals(3L, evaluate("\t1\r\n+\u000b2\f"));
        assertEquals("a\u2003b", evaluate("'a\u2003b'"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("1+"));
        assertTrue(ClsExpression.isAsciiWhitespace('\u000b'));
        assertFalse(ClsExpression.isAsciiWhitespace('\u2003'));
        assertFalse(ClsExpression.isAsciiWhitespace('\u001c'));
    }
}
