package org.soutalab.facet.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

/**
 * resolveNumber used to copy every stareval number literal twice before
 * parsing it: once to drop a trailing unsigned suffix, then again to
 * drop the radix prefix. The digits are now read from bounds in the
 * caller's string and parsed in place. Values and refusals are
 * unchanged across decimal, octal, binary and hex spellings, signed
 * and unsigned; only the NumberFormatException cause wording differs,
 * because the JDK bounds overload names the error index.
 */
class StarevalNumberBoundsParseContractTest {

    private static final FunctionContext EMPTY_CTX = new FunctionContext() {
        @Override
        public boolean hasVariable(String name) {
            return false;
        }

        @Override
        public Expression getVariable(String name) {
            throw new IllegalArgumentException(name);
        }
    };

    private static int evalInt(String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null);
        Expression expression = resolver.resolveExpression(
                Type.Int, Parser.parse(source, IrisOptions.options));
        FunctionReturn ret = new FunctionReturn();
        expression.evaluateTo(EMPTY_CTX, ret);
        return ret.intReturn;
    }

    private static float evalFloat(String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null);
        Expression expression = resolver.resolveExpression(
                Type.Float, Parser.parse(source, IrisOptions.options));
        FunctionReturn ret = new FunctionReturn();
        expression.evaluateTo(EMPTY_CTX, ret);
        return ret.floatReturn;
    }

    @Test
    void radixAndUnsignedSpellingsResolveFromBounds() throws Exception {
        assertEquals(0, evalInt("0"));
        assertEquals(0, evalInt("0u"));
        assertEquals(0, evalInt("00"));
        assertEquals(8, evalInt("010"));
        assertEquals(8, evalInt("010u"));
        assertEquals(511, evalInt("000777U"));
        assertEquals(5, evalInt("0b101"));
        assertEquals(5, evalInt("0B101u"));
        assertEquals(255, evalInt("0xFF"));
        assertEquals(255, evalInt("0XffU"));
        assertEquals(42, evalInt("42"));
        assertEquals(42, evalInt("42u"));
        assertEquals(Integer.MAX_VALUE, evalInt("2147483647"));
        assertEquals(Integer.MAX_VALUE, evalInt("0x7FFFFFFF"));
        assertEquals(-1, evalInt("0xFFFFFFFFu"));
        assertEquals(Integer.MIN_VALUE, evalInt("0x80000000u"));
        assertEquals(-1, evalInt("4294967295u"));
        assertEquals(Integer.MIN_VALUE, evalInt("2147483648u"));
        assertEquals(255.0f, evalFloat("0xFFu"), 1e-6f);
    }

    @Test
    void refusalsKeepTheirShape() {
        // Radix forms past signed range, bad octal digits, and unsigned
        // forms past unsigned range refuse instead of falling through
        // to the float reading, exactly as the copying parse did.
        for (String source : new String[] {
                "08", "09", "018", "0x80000000", "0xFFFFFFFF",
                "020000000000", "0x", "0b", "0xu", "1uu",
                "4294967296u", "0x1FFFFFFFFu"}) {
            RuntimeException refused = assertThrows(RuntimeException.class,
                    () -> evalInt(source), source);
            assertTrue(refused.getMessage().startsWith("Illegal number:"),
                    source + " -> " + refused.getMessage());
        }
        assertThrows(RuntimeException.class, () -> evalFloat("08"));
        assertThrows(RuntimeException.class, () -> evalFloat("020000000000"));
        assertThrows(RuntimeException.class, () -> evalFloat("1.0u"));
    }

    @Test
    void decimalFloatFallbackIsUntouched() throws Exception {
        assertEquals(3.0e9f, evalFloat("3000000000"), 1e-6f);
        assertEquals(1000.0f, evalFloat("1e3"), 1e-6f);
        assertEquals(0.5f, evalFloat("00.5"), 1e-6f);
        assertEquals(1.0f, evalFloat("1f"), 1e-6f);
        assertThrows(RuntimeException.class, () -> evalFloat("1e39"));
        assertThrows(RuntimeException.class, () -> evalInt("3000000000"));
    }
}
