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
 * GLSL bool-selector mix for int/ivec operands and scalar-bool
 * selectors on vectors. {@code addMixBoolSelector} registered
 * only {@code mix(float, float, bool)} and
 * {@code mix(vecN, vecN, bvecN)}, so a custom uniform written
 * {@code mix(dayId, nightId, isRaining)},
 * {@code mix(cellA, cellB, mask)} over ivec/bvec variables, or
 * {@code mix(sunA, sunB, isRaining)} over vec variables with a
 * scalar bool selector failed to resolve and the whole uniform
 * was dropped. These pins resolve and evaluate the missing
 * forms through the real parser + resolver over declared
 * int/ivec/vec/bool/bvec variables, including the
 * float-selector and float-bool neighbours; mismatched
 * selector sizes stay refused.
 */
class IrisFunctionsMixIntBoolSelectorContractTest {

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
    void intScalarBoolSelector() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "dayId", constant(Type.Int, 3),
                "nightId", constant(Type.Int, 7),
                "isRaining", constant(Type.Boolean, true),
                "isClear", constant(Type.Boolean, false));
        assertEquals(7, evaluate(Type.Int,
                "mix(dayId, nightId, isRaining)", variables).intReturn);
        assertEquals(3, evaluate(Type.Int,
                "mix(dayId, nightId, isClear)", variables).intReturn);
    }

    @Test
    void ivecBvecAndScalarBoolSelectors() throws Exception {
        Vector3i cellA = new Vector3i(1, 2, 3);
        Vector3i cellB = new Vector3i(10, 20, 30);
        Map<String, ConstantExpression> variables = Map.of(
                "cellA", constant(VectorType.I_VEC3, cellA),
                "cellB", constant(VectorType.I_VEC3, cellB),
                "mask", constant(VectorType.B_VEC3, new boolean[]{true, false, true}),
                "isRaining", constant(Type.Boolean, true),
                "isClear", constant(Type.Boolean, false));
        Vector3i picked = (Vector3i) evaluate(VectorType.I_VEC3,
                "mix(cellA, cellB, mask)", variables).objectReturn;
        assertEquals(new Vector3i(10, 2, 30), picked);
        assertNotSame(cellA, picked);
        assertNotSame(cellB, picked);
        assertEquals(cellB, evaluate(VectorType.I_VEC3,
                "mix(cellA, cellB, isRaining)", variables).objectReturn);
        assertEquals(cellA, evaluate(VectorType.I_VEC3,
                "mix(cellA, cellB, isClear)", variables).objectReturn);
    }

    @Test
    void vecScalarBoolSelector() throws Exception {
        Vector3f sunA = new Vector3f(0.25f, 0.5f, 0.75f);
        Vector3f sunB = new Vector3f(1.0f, 2.0f, 3.0f);
        Map<String, ConstantExpression> variables = Map.of(
                "sunA", constant(VectorType.VEC3, sunA),
                "sunB", constant(VectorType.VEC3, sunB),
                "isRaining", constant(Type.Boolean, true),
                "isClear", constant(Type.Boolean, false));
        Vector3f picked = (Vector3f) evaluate(VectorType.VEC3,
                "mix(sunA, sunB, isRaining)", variables).objectReturn;
        assertEquals(sunB, picked);
        assertNotSame(sunB, picked);
        assertEquals(sunA, evaluate(VectorType.VEC3,
                "mix(sunA, sunB, isClear)", variables).objectReturn);
    }

    @Test
    void floatNeighboursUnchanged() throws Exception {
        Vector3f sunA = new Vector3f(0.0f, 1.0f, 2.0f);
        Vector3f sunB = new Vector3f(2.0f, 3.0f, 4.0f);
        Map<String, ConstantExpression> variables = Map.of(
                "temperature", constant(Type.Float, 10.0f),
                "isRaining", constant(Type.Boolean, true),
                "sunA", constant(VectorType.VEC3, sunA),
                "sunB", constant(VectorType.VEC3, sunB),
                "mask", constant(VectorType.B_VEC3, new boolean[]{true, false, true}));
        assertEquals(20.0f, evaluate(Type.Float,
                "mix(temperature, 20.0, isRaining)", variables).floatReturn);
        assertEquals(15.0f, evaluate(Type.Float,
                "mix(temperature, 20.0, 0.5)", variables).floatReturn);
        assertEquals(new Vector3f(2.0f, 1.0f, 4.0f), evaluate(VectorType.VEC3,
                "mix(sunA, sunB, mask)", variables).objectReturn);
        assertEquals(new Vector3f(1.0f, 2.0f, 3.0f), evaluate(VectorType.VEC3,
                "mix(sunA, sunB, 0.5)", variables).objectReturn);
    }

    @Test
    void mismatchedSelectorsRefuse() {
        Map<String, ConstantExpression> variables = Map.of(
                "cellA", constant(VectorType.I_VEC3, new Vector3i(1, 2, 3)),
                "cellB", constant(VectorType.I_VEC3, new Vector3i(4, 5, 6)),
                "mask2", constant(VectorType.B_VEC2, new boolean[]{true, false}),
                "dayId", constant(Type.Int, 3),
                "nightId", constant(Type.Int, 7));
        assertThrows(Exception.class, () -> evaluate(VectorType.I_VEC3,
                "mix(cellA, cellB, mask2)", variables));
        // A float selector does not select between ints in GLSL.
        assertThrows(Exception.class, () -> evaluate(Type.Int,
                "mix(dayId, nightId, 0.5)", variables));
    }
}
