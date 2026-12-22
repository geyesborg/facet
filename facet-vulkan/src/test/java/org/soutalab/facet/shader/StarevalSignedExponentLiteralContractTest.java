package org.soutalab.facet.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
 * Signed-exponent float literals in stareval expressions, consumed by
 * shaders.properties custom uniforms/variables. {@code 1e2} and
 * {@code 1.5e3} resolved, but the equally legal GLSL spellings
 * {@code 1e+2} and {@code 1e-2} tokenised as the number {@code 1e}
 * followed by an operator, so resolution threw "Illegal number: 1e"
 * and the whole custom uniform was dropped. The sign belongs to the
 * literal only directly after the exponent marker of a decimal
 * literal: a hex literal keeps its operator ({@code 0x1e+2} is
 * {@code 0x1e + 2}), and a dangling exponent ({@code 1e+}) stays
 * refused instead of being read as a value.
 */
class StarevalSignedExponentLiteralContractTest {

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
    void signedExponentsResolveAsOneLiteral() throws Exception {
        assertEquals(100.0f, evalFloat("1e+2"), EPS);
        assertEquals(0.01f, evalFloat("1e-2"), EPS);
        assertEquals(1500.0f, evalFloat("1.5E+3"), EPS);
        assertEquals(0.25f, evalFloat("2.5e-1"), EPS);
        assertEquals(50.0f, evalFloat(".5e+2"), EPS);
        assertEquals(500.0f, evalFloat("5.e+2"), EPS);
        // The sign is part of the literal, not a binary operator:
        // 2 * 1e+2 is 200, and 1e+2 + 1 is 101.
        assertEquals(200.0f, evalFloat("2.0 * 1e+2"), EPS);
        assertEquals(101.0f, evalFloat("1e+2 + 1.0"), EPS);
        assertEquals(99.0f, evalFloat("1e+2 - 1.0"), EPS);
    }

    @Test
    void unsignedExponentsAndPlainLiteralsUnchanged() throws Exception {
        assertEquals(100.0f, evalFloat("1e2"), EPS);
        assertEquals(1500.0f, evalFloat("1.5e3"), EPS);
        assertEquals(1.5f, evalFloat("1.5"), EPS);
        assertEquals(42, evalInt("42"));
    }

    @Test
    void hexLiteralKeepsItsOperator() throws Exception {
        // 0x1e is a hex integer; the '+' after it is addition, not an
        // exponent sign.
        assertEquals(32, evalInt("0x1e+2"));
        assertEquals(28, evalInt("0x1e-2"));
        assertEquals(16, evalInt("0x10"));
    }

    @Test
    void danglingExponentStaysRefused() {
        assertThrows(Exception.class, () -> evalFloat("1e+"));
        assertThrows(Exception.class, () -> evalFloat("1e-"));
        assertThrows(Exception.class, () -> evalFloat("1e"));
        assertThrows(Exception.class, () -> evalFloat("1e++2"));
    }
}
