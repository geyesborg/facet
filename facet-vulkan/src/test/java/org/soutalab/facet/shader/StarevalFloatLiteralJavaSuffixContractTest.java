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
 * Contract for the float-literal suffix in stareval expressions, consumed
 * by shaders.properties custom uniforms/variables through
 * {@code CustomUniforms.Builder}. The grammar's float suffix is {@code f}
 * ({@code 1f}, pinned beside the integer-literal contract); the Java-only
 * double suffix {@code d}/{@code D} used to slip through bare
 * {@code Float.parseFloat} in the resolver's decimal fallback, so
 * {@code 1d}, {@code 1.0d} and {@code 1e3D} evaluated as canonical float
 * constants instead of refusing like other garbled literals. Plain,
 * exponent, leading-dot and {@code f}/{@code F} forms keep working, and a
 * hex literal ending in {@code d} still resolves as an integer.
 */
class StarevalFloatLiteralJavaSuffixContractTest {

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
    void javaDoubleSuffixRefuses() {
        assertThrows(RuntimeException.class, () -> evalFloat("1d"));
        assertThrows(RuntimeException.class, () -> evalFloat("1D"));
        assertThrows(RuntimeException.class, () -> evalFloat("1.0d"));
        assertThrows(RuntimeException.class, () -> evalFloat("0.5D"));
        assertThrows(RuntimeException.class, () -> evalFloat(".5d"));
        assertThrows(RuntimeException.class, () -> evalFloat("1e3d"));
        assertThrows(RuntimeException.class, () -> evalFloat("1e+3D"));
        assertThrows(RuntimeException.class, () -> evalFloat("3000000000d"));
    }

    @Test
    void plainAndFloatSuffixFormsKeepWorking() throws Exception {
        assertEquals(1.0f, evalFloat("1f"), EPS);
        assertEquals(1.0f, evalFloat("1F"), EPS);
        assertEquals(1.0f, evalFloat("1.0f"), EPS);
        assertEquals(0.5f, evalFloat(".5f"), EPS);
        assertEquals(1000.0f, evalFloat("1e3f"), EPS);
        assertEquals(0.5f, evalFloat("0.5"), EPS);
        assertEquals(1000.0f, evalFloat("1e3"), EPS);
        assertEquals(3.0e9f, evalFloat("3000000000"), EPS);
    }

    @Test
    void hexLiteralEndingInDStillResolvesAsInteger() throws Exception {
        assertEquals(29, evalInt("0x1d"));
        assertEquals(29.0f, evalFloat("0x1d"), EPS);
        assertEquals(13, evalInt("0xD"));
    }
}
