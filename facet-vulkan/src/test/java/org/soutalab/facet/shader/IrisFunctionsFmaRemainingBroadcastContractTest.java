package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.ConstantExpression;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code fma} registers scalar and vec-vec-vec forms, but
 * no scalar-first/middle broadcast mirror, so
 * {@code fma(gain, sunVec, biasVec)},
 * {@code fma(sunVec, gain, biasVec)},
 * {@code fma(gain, scale, biasVec)} and
 * {@code fma(gain, sunVec, bias)} failed to resolve and
 * dropped the custom uniform. These pins resolve and
 * evaluate the four forms through the real parser +
 * resolver over declared variables, including the scalar
 * and vec-vec-vec neighbours; mismatched sizes stay
 * refused.
 */
class IrisFunctionsFmaRemainingBroadcastContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        if (value instanceof Integer i) {
            holder.intReturn = i;
        }
        if (value instanceof Float f) {
            holder.floatReturn = f;
        }
        if (value instanceof Boolean b) {
            holder.booleanReturn = b;
        }
        return type.createConstant(holder);
    }

    private static FunctionReturn evaluate(Type target, String source,
                                           Map<String, ConstantExpression> variables) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = variables.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(target, element);
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                return variables.get(name);
            }

            @Override
            public boolean hasVariable(String name) {
                return variables.containsKey(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn;
    }

    private static Map<String, ConstantExpression> variables() {
        return Map.of(
                "gain", constant(Type.Float, 2.0f),
                "scale", constant(Type.Float, 3.0f),
                "bias", constant(Type.Float, 0.5f),
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 3.0f)),
                "biasVec", constant(VectorType.VEC3, new Vector3f(0.5f, -1.0f, 0.25f)));
    }

    @Test
    void scalarFirstAndMiddleScalarResolve() throws Exception {
        Map<String, ConstantExpression> variables = variables();
        assertEquals(new Vector3f(2.5f, 3.0f, 6.25f),
                evaluate(VectorType.VEC3, "fma(gain, sunVec, biasVec)", variables).objectReturn);
        assertEquals(new Vector3f(2.5f, 3.0f, 6.25f),
                evaluate(VectorType.VEC3, "fma(sunVec, gain, biasVec)", variables).objectReturn);
    }

    @Test
    void scalarScalarVecAndScalarVecScalarResolve() throws Exception {
        Map<String, ConstantExpression> variables = variables();
        assertEquals(new Vector3f(6.5f, 5.0f, 6.25f),
                evaluate(VectorType.VEC3, "fma(gain, scale, biasVec)", variables).objectReturn);
        assertEquals(new Vector3f(2.5f, 4.5f, 6.5f),
                evaluate(VectorType.VEC3, "fma(gain, sunVec, bias)", variables).objectReturn);
    }

    @Test
    void vec2AndVec4FormsResolve() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "gain", constant(Type.Float, 2.0f),
                "pair", constant(VectorType.VEC2, new Vector2f(1.0f, -1.0f)),
                "pairBias", constant(VectorType.VEC2, new Vector2f(0.5f, 0.25f)),
                "quad", constant(VectorType.VEC4, new Vector4f(1.0f, 2.0f, 3.0f, 4.0f)));
        assertEquals(new Vector2f(2.5f, -1.75f),
                evaluate(VectorType.VEC2, "fma(gain, pair, pairBias)", variables).objectReturn);
        assertEquals(new Vector4f(7.0f, 8.0f, 9.0f, 10.0f),
                evaluate(VectorType.VEC4, "fma(gain, 3.0, quad)", variables).objectReturn);
    }

    @Test
    void scalarAndVecNeighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = variables();
        assertEquals(6.5f, evaluate(Type.Float, "fma(gain, scale, bias)", variables).floatReturn);
        assertEquals(new Vector3f(1.5f, 3.0f, 9.25f),
                evaluate(VectorType.VEC3, "fma(sunVec, sunVec, biasVec)", variables).objectReturn);
    }

    @Test
    void mismatchedSizesStayRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "gain", constant(Type.Float, 2.0f),
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 3.0f)),
                "pairBias", constant(VectorType.VEC2, new Vector2f(0.5f, 0.25f)));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "fma(gain, sunVec, pairBias)", variables));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "fma(sunVec, gain, pairBias)", variables));
    }
}
