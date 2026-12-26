package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The parser's operator token tables are built once instead of a fresh
 * {@code List.of} per operand/operator check. Longest-first order is
 * the contract: {@code >>>} must win over {@code >>}, {@code <=} over
 * {@code <}, and every binary and unary operator must still parse and
 * evaluate exactly as before.
 */
class ClsOperatorTokenTableContractTest {

    private static Object evaluate(String source) {
        return ClsExpression.compile(source).evaluate(Map.of(), Map.of(),
                (name, arguments) -> List.copyOf(arguments));
    }

    @Test
    void longestOperatorWins() {
        assertEquals(4611686018427387902L, evaluate("-8>>>2"));
        assertEquals(-2L, evaluate("-8>>2"));
        assertEquals(32L, evaluate("8<<2"));
        assertEquals(true, evaluate("2<=2"));
        assertEquals(false, evaluate("2>=3"));
        assertEquals(true, evaluate("2<3"));
        assertEquals(false, evaluate("2>3"));
        assertEquals(true, evaluate("2==2"));
        assertEquals(true, evaluate("2!=3"));
    }

    @Test
    void everyBinaryOperatorStillEvaluates() {
        assertEquals(7L, evaluate("3+4"));
        assertEquals(-1L, evaluate("3-4"));
        assertEquals(12L, evaluate("3*4"));
        assertEquals(3L, evaluate("7/2"));
        assertEquals(1L, evaluate("7%3"));
        assertEquals(2L, evaluate("3&6"));
        assertEquals(7L, evaluate("3|6"));
        assertEquals(5L, evaluate("3^6"));
        assertEquals(true, evaluate("true&&false||true"));
        assertEquals(14L, evaluate("2+3*4"));
        assertEquals(20L, evaluate("(2+3)*4"));
    }

    @Test
    void everyUnaryOperatorStillEvaluates() {
        assertEquals(-5L, evaluate("-5"));
        assertEquals(5L, evaluate("+5"));
        assertEquals(false, evaluate("!true"));
        assertEquals(-6L, evaluate("~5"));
        assertEquals(5L, evaluate("--5"));
        assertEquals(-5L, evaluate("-+5"));
    }

    @Test
    void garbledOperatorsStillRefuse() {
        assertThrows(IllegalArgumentException.class, () -> evaluate("2++"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2**3"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2<>3"));
        assertThrows(IllegalArgumentException.class, () -> evaluate("2&&"));
        assertThrows(IllegalArgumentException.class, () -> evaluate(""));
    }
}
