package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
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
 * Scalar-broadcast binary float functions. {@code pow},
 * {@code atan}/{@code atan2} and two-argument {@code log}
 * registered only the scalar and vec-vec forms, so a custom
 * uniform written {@code pow(sunVec, 2.0)},
 * {@code pow(2.0, sunVec)}, {@code atan(sunVec, 1.0)} or
 * {@code log(2.0, sunVec)} failed to resolve and the whole
 * uniform was dropped, unlike {@code mod}/{@code min}/
 * {@code step} which already broadcast a scalar. These pins
 * resolve and evaluate the broadcast forms through the real
 * parser + resolver over declared vec/float variables,
 * including the scalar and vec-vec neighbours; mismatched
 * vector sizes stay refused.
 */
class IrisFunctionsScalarBroadcastBinaryContractTest {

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

    private static void assertVecClose(Vector3f expected, Object actual) {
        Vector3f value = (Vector3f) actual;
        assertEquals(expected.x, value.x, 1e-6f);
        assertEquals(expected.y, value.y, 1e-6f);
        assertEquals(expected.z, value.z, 1e-6f);
    }

    @Test
    void powBroadcastsScalar() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(2.0f, 3.0f, 4.0f)),
                "exponents", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 3.0f)),
                "two", constant(Type.Float, 2.0f));
        assertEquals(new Vector3f(4.0f, 9.0f, 16.0f), evaluate(VectorType.VEC3,
                "pow(sunVec, two)", variables).objectReturn);
        assertEquals(new Vector3f(2.0f, 4.0f, 8.0f), evaluate(VectorType.VEC3,
                "pow(two, exponents)", variables).objectReturn);
    }

    @Test
    void atanBroadcastsScalar() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "ys", constant(VectorType.VEC3, new Vector3f(0.0f, 1.0f, -1.0f)),
                "xs", constant(VectorType.VEC3, new Vector3f(1.0f, 0.0f, -1.0f)),
                "one", constant(Type.Float, 1.0f));
        float quarterPi = (float) Math.atan2(1.0, 1.0);
        assertVecClose(new Vector3f(0.0f, quarterPi, -quarterPi), evaluate(VectorType.VEC3,
                "atan(ys, one)", variables).objectReturn);
        assertVecClose(new Vector3f(quarterPi, (float) Math.atan2(1.0, 0.0),
                        (float) Math.atan2(1.0, -1.0)), evaluate(VectorType.VEC3,
                "atan(one, xs)", variables).objectReturn);
        assertVecClose(new Vector3f(0.0f, quarterPi, -quarterPi), evaluate(VectorType.VEC3,
                "atan2(ys, one)", variables).objectReturn);
        assertVecClose(new Vector3f(quarterPi, (float) Math.atan2(1.0, 0.0),
                        (float) Math.atan2(1.0, -1.0)), evaluate(VectorType.VEC3,
                "atan2(one, xs)", variables).objectReturn);
    }

    @Test
    void logBroadcastsScalar() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "values", constant(VectorType.VEC3, new Vector3f(2.0f, 4.0f, 8.0f)),
                "bases", constant(VectorType.VEC3, new Vector3f(2.0f, 4.0f, 8.0f)),
                "two", constant(Type.Float, 2.0f),
                "sixtyFour", constant(Type.Float, 64.0f));
        assertVecClose(new Vector3f(1.0f, 2.0f, 3.0f), evaluate(VectorType.VEC3,
                "log(two, values)", variables).objectReturn);
        assertVecClose(new Vector3f(6.0f, 3.0f, 2.0f), evaluate(VectorType.VEC3,
                "log(bases, sixtyFour)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(2.0f, 3.0f, 4.0f)),
                "exponents", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 3.0f)),
                "two", constant(Type.Float, 2.0f),
                "three", constant(Type.Float, 3.0f));
        assertEquals(8.0f, evaluate(Type.Float,
                "pow(two, three)", variables).floatReturn);
        assertEquals(new Vector3f(2.0f, 9.0f, 64.0f), evaluate(VectorType.VEC3,
                "pow(sunVec, exponents)", variables).objectReturn);
        assertEquals((float) Math.atan2(1.0, 1.0), evaluate(Type.Float,
                "atan(two, two)", variables).floatReturn);
        assertVecClose(new Vector3f(1.0f, 1.0f, 1.0f), evaluate(VectorType.VEC3,
                "log(sunVec, sunVec)", variables).objectReturn);
    }

    @Test
    void mismatchedVectorsRefuse() {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(2.0f, 3.0f, 4.0f)),
                "pair", constant(VectorType.VEC2, new Vector2f(1.0f, 2.0f)));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC3,
                "pow(sunVec, pair)", variables));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC3,
                "atan(sunVec, pair)", variables));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC3,
                "log(pair, sunVec)", variables));
    }
}
