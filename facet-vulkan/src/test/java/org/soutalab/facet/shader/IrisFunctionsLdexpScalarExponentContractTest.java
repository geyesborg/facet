package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector3f;
import org.joml.Vector3i;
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
 * Scalar-exponent {@code ldexp}. Only {@code ldexp(float,int)}
 * and {@code ldexp(vecN,ivecN)} were registered, so a custom
 * uniform written {@code ldexp(sunVec, 2)} failed to resolve
 * and the whole uniform was dropped, unlike {@code mod}/
 * {@code min}/{@code step} which broadcast a scalar. These
 * pins resolve and evaluate the broadcast form through the
 * real parser + resolver over declared vec/ivec/float/int
 * variables, including the scalar and vec-ivec neighbours;
 * mismatched ivec sizes stay refused.
 */
class IrisFunctionsLdexpScalarExponentContractTest {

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

    private static FunctionReturn evaluate(Type targetType, String source,
                                           Map<String, ConstantExpression> variables) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = variables.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(targetType, element);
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

    @Test
    void scalarExponentBroadcasts() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.5f, -2.0f, 0.25f)),
                "two", constant(Type.Int, 2),
                "minusOne", constant(Type.Int, -1));
        assertEquals(new Vector3f(6.0f, -8.0f, 1.0f), evaluate(VectorType.VEC3,
                "ldexp(sunVec, two)", variables).objectReturn);
        assertEquals(new Vector3f(0.75f, -1.0f, 0.125f), evaluate(VectorType.VEC3,
                "ldexp(sunVec, minusOne)", variables).objectReturn);
    }

    @Test
    void scalarExponentBroadcastsVec2() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "pair", constant(VectorType.VEC2, new Vector2f(3.0f, 5.0f)),
                "three", constant(Type.Int, 3));
        assertEquals(new Vector2f(24.0f, 40.0f), evaluate(VectorType.VEC2,
                "ldexp(pair, three)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.5f, -2.0f, 0.25f)),
                "exponents", constant(VectorType.I_VEC3, new Vector3i(1, 2, 3)),
                "value", constant(Type.Float, 1.5f),
                "two", constant(Type.Int, 2));
        assertEquals(6.0f, evaluate(Type.Float,
                "ldexp(value, two)", variables).floatReturn);
        assertEquals(new Vector3f(3.0f, -8.0f, 2.0f), evaluate(VectorType.VEC3,
                "ldexp(sunVec, exponents)", variables).objectReturn);
    }

    @Test
    void mismatchedIvecRefuses() {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.5f, -2.0f, 0.25f)),
                "pairExponents", constant(VectorType.I_VEC2, new Vector2i(1, 2)));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC3,
                "ldexp(sunVec, pairExponents)", variables));
    }
}
