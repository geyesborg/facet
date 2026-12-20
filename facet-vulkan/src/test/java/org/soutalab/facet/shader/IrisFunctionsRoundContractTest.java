package org.soutalab.facet.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * Contract for the stareval {@code round(x)} seats (round 23 reserve 2):
 * the float-returning overload must stay in the float domain like the
 * floor/ceil functions registered beside it. Routing it through
 * {@code Math.round(float)} narrowed the result to int range:
 * {@code round(3e9)} returned 2147483648, {@code round(NaN)} returned 0,
 * and {@code round(+-Inf)} returned +-2147483648. The fix evaluates in
 * double domain with the same half-up ties, so float results saturate
 * at the float domain's own bounds; the int-returning overload keeps
 * {@code Math.round}'s int-range saturation, pinned here too.
 */
class IrisFunctionsRoundContractTest {

    private static final float EPS = 1e-6f;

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

    private static float evalFloat(String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null);
        Expression expression = resolver.resolveExpression(Type.Float, Parser.parse(source, IrisOptions.options));
        FunctionReturn ret = new FunctionReturn();
        expression.evaluateTo(EMPTY_CTX, ret);
        return ret.floatReturn;
    }

    private static int evalInt(String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null);
        Expression expression = resolver.resolveExpression(Type.Int, Parser.parse(source, IrisOptions.options));
        FunctionReturn ret = new FunctionReturn();
        expression.evaluateTo(EMPTY_CTX, ret);
        return ret.intReturn;
    }

    @Test
    void ordinaryValuesKeepHalfUpTies() throws Exception {
        assertEquals(0.0f, evalFloat("round(0.0)"), EPS);
        assertEquals(2.0f, evalFloat("round(2.4)"), EPS);
        assertEquals(3.0f, evalFloat("round(2.5)"), EPS);
        assertEquals(1.0f, evalFloat("round(0.6)"), EPS);
        assertEquals(-2.0f, evalFloat("round(0.0 - 2.5)"), EPS);
        assertEquals(-3.0f, evalFloat("round(0.0 - 2.6)"), EPS);

        assertEquals(2, evalInt("round(2.4)"));
        assertEquals(3, evalInt("round(2.5)"));
        assertEquals(-2, evalInt("round(0.0 - 2.5)"));
    }

    @Test
    void magnitudesBeyondIntRangeStayInFloatDomain() throws Exception {
        // Math.round(float) clamped every one of these to +-2147483648.
        assertEquals(3.0e9f, evalFloat("round(3000000000.0)"), EPS);
        assertEquals(-3.0e9f, evalFloat("round(0.0 - 3000000000.0)"), EPS);
        assertEquals(1.0e11f, evalFloat("round(100000000000.0)"), EPS);
    }

    @Test
    void nonFiniteInputsPropagateInFloatDomain() throws Exception {
        assertTrue(Float.isNaN(evalFloat("round(0.0 / 0.0)")), "round(NaN) must stay NaN");
        assertEquals(Float.POSITIVE_INFINITY, evalFloat("round(1.0 / 0.0)"), 0.0f);
        assertEquals(Float.NEGATIVE_INFINITY, evalFloat("round(0.0 - 1.0 / 0.0)"), 0.0f);
    }

    @Test
    void intSeatSaturatesAtIntBounds() throws Exception {
        // The int-returning overload already saturates via Math.round;
        // pin that contract so the float fix cannot regress it.
        assertEquals(Integer.MAX_VALUE, evalInt("round(3000000000.0)"));
        assertEquals(Integer.MIN_VALUE, evalInt("round(0.0 - 3000000000.0)"));
        assertEquals(Integer.MAX_VALUE, evalInt("round(1.0 / 0.0)"));
        assertEquals(Integer.MIN_VALUE, evalInt("round(0.0 - 1.0 / 0.0)"));
        assertEquals(0, evalInt("round(0.0 / 0.0)"));
    }
}
