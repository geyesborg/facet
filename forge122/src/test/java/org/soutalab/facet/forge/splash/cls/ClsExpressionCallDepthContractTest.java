package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A call node's depth is its deepest argument plus one (one for no
 * arguments), and that depth is what the expression depth limit
 * checks. Walking the argument list in place must keep exactly
 * that height wherever the deepest argument sits, receiver
 * included, and keep argument evaluation order and values.
 */
class ClsExpressionCallDepthContractTest {

    private static Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(),
                (name, arguments) -> List.copyOf(arguments));
    }

    private static String wrap(String source, int calls) {
        String wrapped = source;
        for (int i = 0; i < calls; i++) wrapped = "f(" + wrapped + ")";
        return wrapped;
    }

    @Test
    void argumentValuesAndOrderStay() {
        assertEquals(List.of(), evaluate("f()"));
        assertEquals(List.of(1L), evaluate("f(1)"));
        assertEquals(List.of(1L, List.of(2L), 3L), evaluate("f(1, g(2), 3)"));
        assertEquals(List.of(5L, 3L), evaluate("5.min(3)"));
        assertEquals(List.of(List.of(5L), 3L), evaluate("g(5).min(3)"));
    }

    @Test
    void depthLimitBoundaryStays() {
        // f() has depth 1, so 31 wrappers reach the limit of 32.
        ClsExpression.compile(wrap("f()", 31));
        assertThrows(IllegalArgumentException.class,
                () -> ClsExpression.compile(wrap("f()", 32)));
        // f(1) has depth 2.
        ClsExpression.compile(wrap("f(1)", 30));
        assertThrows(IllegalArgumentException.class,
                () -> ClsExpression.compile(wrap("f(1)", 31)));
    }

    @Test
    void deepestArgumentDecidesWhereverItSits() {
        // Each of these has depth 4: the deepest argument (depth 3)
        // is first, middle, last, or the receiver.
        for (String source : List.of(
                "f(g(g(1)), 2, 3)",
                "f(1, g(g(1)), 3)",
                "f(1, 2, g(g(1)))",
                "g(g(1)).min(3)")) {
            ClsExpression.compile(wrap(source, 28));
            assertThrows(IllegalArgumentException.class,
                    () -> ClsExpression.compile(wrap(source, 29)), source);
        }
    }
}
