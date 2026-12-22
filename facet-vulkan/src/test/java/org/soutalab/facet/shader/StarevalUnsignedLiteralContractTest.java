package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL integer literals may carry an unsigned suffix (1u, 0xFFu, 0b101u,
 * 010u), but every suffixed literal was refused as an illegal number and
 * the custom uniform dropped. Facet has no uint type, so the unsigned
 * 32-bit value's bits are carried in the signed int, as the pack/unpack
 * functions already do. Bare literals keep their existing contract,
 * including refusing bare radix forms past signed range.
 */
class StarevalUnsignedLiteralContractTest {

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
    void suffixedRadixFormsResolve() throws Exception {
        assertEquals(1, evalInt("1u"));
        assertEquals(1, evalInt("1U"));
        assertEquals(255, evalInt("255u"));
        assertEquals(255, evalInt("0xFFu"));
        assertEquals(255, evalInt("0XffU"));
        assertEquals(5, evalInt("0b101u"));
        assertEquals(8, evalInt("010u"));
        assertEquals(255.0f, evalFloat("0xFFu"), 1e-6f);
    }

    @Test
    void highBitPatternsCarryAsIntBits() throws Exception {
        assertEquals(-1, evalInt("0xFFFFFFFFu"));
        assertEquals(Integer.MIN_VALUE, evalInt("0x80000000u"));
        assertEquals(-1, evalInt("4294967295u"));
        assertEquals(Integer.MIN_VALUE, evalInt("2147483648u"));
    }

    @Test
    void bareNeighboursKeepTheirContract() throws Exception {
        assertEquals(255, evalInt("0xFF"));
        assertEquals(42, evalInt("42"));
        assertThrows(RuntimeException.class, () -> evalInt("0xFFFFFFFF"));
        assertThrows(RuntimeException.class, () -> evalInt("08"));
    }

    @Test
    void outOfRangeAndFloatSuffixesStayRefused() {
        assertThrows(RuntimeException.class, () -> evalInt("4294967296u"));
        assertThrows(RuntimeException.class, () -> evalInt("0x1FFFFFFFFu"));
        assertThrows(RuntimeException.class, () -> evalFloat("1.0u"));
        assertThrows(RuntimeException.class, () -> evalInt("1uu"));
        assertThrows(RuntimeException.class, () -> evalInt("0xu"));
    }
}
