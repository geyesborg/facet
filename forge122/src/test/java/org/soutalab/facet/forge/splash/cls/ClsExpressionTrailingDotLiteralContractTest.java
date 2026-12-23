package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A trailing fraction dot is part of the number ({@code 5.},
 * {@code 5.e2}): the leading-dot form ({@code .5}) already lands and
 * the CEM number grammar accepts the trailing form, so refusing it
 * dropped the whole splash expression. A dot before a name stays the
 * method-call dot ({@code 5.min(3)}), padded or not.
 */
class ClsExpressionTrailingDotLiteralContractTest {

    private static Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(),
                (name, arguments) -> List.copyOf(arguments));
    }

    @Test
    void trailingDotLiteralsLand() {
        assertEquals(5.0, evaluate("5."));
        assertEquals(500.0, evaluate("5.e2"));
        assertEquals(6.0, evaluate("5.+1"));
        assertEquals(6.0, evaluate("5. + 1"));
        assertEquals(5.0, evaluate("(5.)"));
        assertEquals(1000.0, evaluate("1_000."));
        assertEquals(true, evaluate("5.==5"));
        assertEquals(0.5, evaluate(".5"));
        assertEquals(5.5, evaluate("5.5"));
        assertEquals(123L, evaluate("123"));
    }

    @Test
    void methodCallDotStaysAMethodCall() {
        assertEquals(List.of(5L, 3L), evaluate("5.min(3)"));
        assertEquals(List.of(5L, 3L), evaluate("5. min(3)"));
        assertEquals(List.of(5L, 3L), evaluate("5.max(3)"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("5.foo(1)"));
    }

    @Test
    void garbledDotsStillRefuse() {
        assertThrows(IllegalArgumentException.class, () -> evaluate("."));
        assertThrows(IllegalArgumentException.class, () -> evaluate("5..5"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("5.e"));
        assertThrows(IllegalArgumentException.class, () -> evaluate(".e2"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("5.5.5"));
    }
}
