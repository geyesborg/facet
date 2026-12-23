package org.soutalab.facet.shader.stareval.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.stareval.exception.ParseException;

/**
 * A parenthesised expression directly after a complete expression is
 * juxtaposition, not a call: {@code 1(2)}, {@code a.b(1)}, {@code (1)(2)}
 * and {@code f(1)(2)} used to push only the bracket contents and silently
 * drop the left side, so the custom uniform evaluated the argument
 * instead of refusing like {@code a b} does. Bracketed expressions after
 * an identifier (a call), an operator, an enclosing bracket, or nothing
 * are unchanged.
 */
class StarevalJuxtaposedParenthesisContractTest {

    private static void assertRefused(String input) {
        assertThrows(ParseException.class, () -> Parser.parse(input, IrisOptions.options), input);
    }

    @Test
    void juxtaposedParenthesisIsRefused() {
        assertRefused("1(2)");
        assertRefused("1 (2)");
        assertRefused("a.b(1)");
        assertRefused("(1)(2)");
        assertRefused("f(1)(2)");
        assertRefused("1()");
        assertRefused("a.b()");
        assertRefused("g(1(2))");
    }

    @Test
    void bracketedAndCallFormsAreUnchanged() throws ParseException {
        assertEquals("Number{2}", Parser.parse("(2)", IrisOptions.options).toString());
        assertEquals("Number{2}", Parser.parse("((2))", IrisOptions.options).toString());
        assertEquals("FunctionCall{f {[Number{2}]} }",
                Parser.parse("f(2)", IrisOptions.options).toString());
        assertEquals("FunctionCall{f {[Number{2}]} }",
                Parser.parse("f (2)", IrisOptions.options).toString());
        assertNotNull(Parser.parse("-(2)", IrisOptions.options));
        assertNotNull(Parser.parse("1 + (2)", IrisOptions.options));
        assertNotNull(Parser.parse("f(1, 2)", IrisOptions.options));
        assertNotNull(Parser.parse("a.b", IrisOptions.options));
        assertNotNull(Parser.parse("(1) + 2", IrisOptions.options));
    }
}
