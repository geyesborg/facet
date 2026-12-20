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
 * Contract for integer literals in stareval expressions (round 23
 * reserve 3), consumed by shaders.properties custom uniforms/variables
 * through {@code CustomUniforms.Builder}. A literal that spells a radix
 * form ({@code 0x}/{@code 0X} hex, {@code 0b}/{@code 0B} binary, leading-
 * zero all-digit octal) must parse in its own radix or be refused -
 * never silently re-interpreted as a decimal float. Previously
 * {@code 0X10}/{@code 0B101} fell into the octal branch and were refused
 * outright; {@code 08} and {@code 018} silently evaluated as the decimal
 * floats 8.0/18.0 in float context; and an octal literal overflowing int
 * range such as {@code 010000000000} silently evaluated as 1.0e10.
 * Decimal literals keep the int-then-float fallback, but a literal that
 * only parses to a non-finite float ({@code 1e39}) is refused too, the
 * same contract the CEM expression seat already enforces.
 */
class StarevalIntLiteralContractTest {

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
    void radixPrefixesResolveInTheirOwnRadix() throws Exception {
        assertEquals(16, evalInt("0x10"));
        assertEquals(16, evalInt("0X10"));
        assertEquals(255, evalInt("0xFF"));
        assertEquals(255, evalInt("0Xff"));
        assertEquals(5, evalInt("0b101"));
        assertEquals(5, evalInt("0B101"));
        assertEquals(8, evalInt("010"));
        assertEquals(0, evalInt("0"));
        assertEquals(0, evalInt("00"));
        assertEquals(511, evalInt("000777"));
        assertEquals(42, evalInt("42"));
        assertEquals(Integer.MAX_VALUE, evalInt("2147483647"));
        assertEquals(Integer.MAX_VALUE, evalInt("0x7FFFFFFF"));

        // The Int -> Float implicit cast carries every radix form into
        // float context too.
        assertEquals(16.0f, evalFloat("0x10"), EPS);
        assertEquals(16.0f, evalFloat("0X10"), EPS);
        assertEquals(5.0f, evalFloat("0b101"), EPS);
        assertEquals(8.0f, evalFloat("010"), EPS);
    }

    @Test
    void outOfRangeRadixLiteralsRefuse() {
        // int-range overflow in a non-decimal radix is a refusal, never a
        // wrap, a truncation, or a silent decimal-float fallback.
        assertThrows(RuntimeException.class, () -> evalInt("0x80000000"));
        assertThrows(RuntimeException.class, () -> evalInt("0xFFFFFFFF"));
        assertThrows(RuntimeException.class, () -> evalInt("0b100000000000000000000000000000000"));
        assertThrows(RuntimeException.class, () -> evalInt("020000000000"));
        assertThrows(RuntimeException.class, () -> evalInt("0x"));
        assertThrows(RuntimeException.class, () -> evalInt("0b"));

        assertThrows(RuntimeException.class, () -> evalFloat("0xFFFFFFFF"));
        // The critical silent-corruption case: an out-of-int-range octal
        // literal used to fall back to Float.parseFloat and evaluate as
        // 1.0e10 in decimal.
        assertThrows(RuntimeException.class, () -> evalFloat("020000000000"));
        // Java hex-float syntax (0x1p4) is not part of this grammar; a
        // prefixed literal must not escape its radix into parseFloat.
        assertThrows(RuntimeException.class, () -> evalFloat("0x1p4"));
    }

    @Test
    void invalidOctalDigitsRefuse() {
        // 8 and 9 are not octal digits. An all-digit leading-zero literal
        // containing either must refuse in both contexts instead of being
        // silently re-read as decimal (08 -> 8.0, 018 -> 18.0).
        assertThrows(RuntimeException.class, () -> evalInt("08"));
        assertThrows(RuntimeException.class, () -> evalFloat("08"));
        assertThrows(RuntimeException.class, () -> evalInt("09"));
        assertThrows(RuntimeException.class, () -> evalFloat("018"));
    }

    @Test
    void nonFiniteDecimalLiteralRefuses() {
        // Float.parseFloat saturates overflow to Infinity; a literal that
        // cannot be represented must refuse rather than inject a
        // non-finite constant into a uniform (same contract as the CEM
        // seat's isFinite check).
        assertThrows(RuntimeException.class, () -> evalFloat("1e39"));
        assertThrows(RuntimeException.class, () -> evalFloat("1e400"));
    }

    @Test
    void decimalFormsKeepIntThenFloatFallback() throws Exception {
        assertEquals(7, evalInt("7"));
        assertEquals(3.0e9f, evalFloat("3000000000"), EPS);
        assertEquals(1000.0f, evalFloat("1e3"), EPS);
        assertEquals(0.5f, evalFloat("0.5"), EPS);
        assertEquals(0.5f, evalFloat("00.5"), EPS);
        assertEquals(9.5f, evalFloat("09.5"), EPS);
        assertEquals(0.0f, evalFloat("0e3"), EPS);
        assertEquals(0.5f, evalFloat(".5"), EPS);
        assertEquals(1.0f, evalFloat("1f"), EPS);
    }

    @Test
    void decimalOverflowInIntContextRefuses() {
        // A decimal literal wider than int range becomes a Float constant,
        // which cannot reach an int target (no Float -> Int cast), so the
        // declaration is refused. Pin that contract.
        assertThrows(RuntimeException.class, () -> evalInt("3000000000"));
    }
}
