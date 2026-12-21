package org.soutalab.facet.shader;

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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Scalar-first {@code min}/{@code max}. The vec-first forms
 * {@code min(vecN, float)} and {@code min(ivecN, int)} resolved,
 * but {@code min(0.0, sunVec)} or {@code max(240, cell)} failed
 * to resolve and dropped the custom uniform, unlike
 * {@code step(float, vecN)} and the scalar-first bitwise forms.
 * These pins resolve and evaluate the scalar-first vec/ivec
 * forms through the real parser + resolver over declared
 * variables, including the vec-first neighbours; mismatched
 * vector sizes stay refused.
 */
class IrisFunctionsScalarFirstMinMaxContractTest {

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
    void scalarFirstMinMaxVec() throws Exception {
        Vector3f sun = new Vector3f(-1.0f, 0.5f, 2.0f);
        Map<String, ConstantExpression> variables = Map.of(
                "floor", constant(Type.Float, 0.0f),
                "ceil", constant(Type.Float, 1.0f),
                "sunVec", constant(VectorType.VEC3, sun));
        Object result = evaluate(VectorType.VEC3,
                "min(ceil, sunVec)", variables).objectReturn;
        assertEquals(new Vector3f(-1.0f, 0.5f, 1.0f), result);
        assertNotSame(sun, result);
        assertEquals(new Vector3f(0.0f, 0.5f, 2.0f), evaluate(VectorType.VEC3,
                "max(floor, sunVec)", variables).objectReturn);
    }

    @Test
    void scalarFirstMinMaxIvec() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "lo", constant(Type.Int, 0),
                "hi", constant(Type.Int, 240),
                "cell", constant(VectorType.I_VEC3, new Vector3i(-5, 100, 300)));
        assertEquals(new Vector3i(-5, 100, 240), evaluate(VectorType.I_VEC3,
                "min(hi, cell)", variables).objectReturn);
        assertEquals(new Vector3i(0, 100, 300), evaluate(VectorType.I_VEC3,
                "max(lo, cell)", variables).objectReturn);
    }

    @Test
    void vecFirstNeighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "ceil", constant(Type.Float, 1.0f),
                "hi", constant(Type.Int, 240),
                "sunVec", constant(VectorType.VEC3, new Vector3f(-1.0f, 0.5f, 2.0f)),
                "cell", constant(VectorType.I_VEC3, new Vector3i(-5, 100, 300)));
        assertEquals(new Vector3f(-1.0f, 0.5f, 1.0f), evaluate(VectorType.VEC3,
                "min(sunVec, ceil)", variables).objectReturn);
        assertEquals(new Vector3i(-5, 100, 240), evaluate(VectorType.I_VEC3,
                "min(cell, hi)", variables).objectReturn);
    }

    @Test
    void mismatchedVectorSizesStayRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 3.0f)),
                "pair", constant(VectorType.VEC2, new org.joml.Vector2f(1.0f, 2.0f)));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC3,
                "min(pair, sunVec)", variables));
    }
}
