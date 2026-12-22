package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector3i;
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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL equal/notEqual return a bvec component-wise. Only the
 * bool-returning forms (all-equal / any-differ) were registered, so a
 * bvec custom uniform fed by equal(sunVec, vec3(0.0)),
 * notEqual(cell, ivec3(0)) or equal(flagsA, flagsB) dropped while
 * lessThan and friends resolve to a bvec. These pins resolve and
 * evaluate the bvec forms through the real parser + resolver over
 * declared variables, including the bool neighbours; mismatched
 * sizes stay refused.
 */
class IrisFunctionsEqualNotEqualBvecContractTest {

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

    private static final Map<String, ConstantExpression> VARIABLES = Map.of(
            "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 0.0f, 3.0f)),
            "pair", constant(VectorType.VEC2, new Vector2f(1.0f, 2.0f)),
            "quad", constant(VectorType.VEC4, new Vector4f(1.0f, 2.0f, 3.0f, 4.0f)),
            "cell", constant(VectorType.I_VEC3, new Vector3i(1, 0, 3)),
            "flags", constant(VectorType.B_VEC3, new boolean[]{true, false, true}));

    private static FunctionReturn evaluate(Type targetType, String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = VARIABLES.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(targetType, element);
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                return VARIABLES.get(name);
            }

            @Override
            public boolean hasVariable(String name) {
                return VARIABLES.containsKey(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn;
    }

    @Test
    void equalVecForms() throws Exception {
        assertArrayEquals(new boolean[]{true, false, true},
                (boolean[]) evaluate(VectorType.B_VEC3, "equal(sunVec, vec3(1.0, 2.0, 3.0))").objectReturn);
        assertArrayEquals(new boolean[]{true, true},
                (boolean[]) evaluate(VectorType.B_VEC2, "equal(pair, vec2(1.0, 2.0))").objectReturn);
        assertArrayEquals(new boolean[]{true, false, true, false},
                (boolean[]) evaluate(VectorType.B_VEC4, "equal(quad, vec4(1.0, 0.0, 3.0, 0.0))").objectReturn);
    }

    @Test
    void notEqualVecAndIvecForms() throws Exception {
        assertArrayEquals(new boolean[]{false, true, false},
                (boolean[]) evaluate(VectorType.B_VEC3, "notEqual(sunVec, vec3(1.0, 2.0, 3.0))").objectReturn);
        assertArrayEquals(new boolean[]{true, false, true},
                (boolean[]) evaluate(VectorType.B_VEC3, "equal(cell, ivec3(1, 2, 3))").objectReturn);
        assertArrayEquals(new boolean[]{false, true, false},
                (boolean[]) evaluate(VectorType.B_VEC3, "notEqual(cell, ivec3(1, 2, 3))").objectReturn);
    }

    @Test
    void equalBvecForms() throws Exception {
        assertArrayEquals(new boolean[]{true, true, false},
                (boolean[]) evaluate(VectorType.B_VEC3, "equal(flags, bvec3(true, false, false))").objectReturn);
        assertArrayEquals(new boolean[]{false, false, true},
                (boolean[]) evaluate(VectorType.B_VEC3, "notEqual(flags, bvec3(true, false, false))").objectReturn);
    }

    @Test
    void boolNeighboursStillResolve() throws Exception {
        assertFalse(evaluate(Type.Boolean, "equal(sunVec, vec3(1.0, 2.0, 3.0))").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "equal(sunVec, vec3(1.0, 0.0, 3.0))").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "notEqual(cell, ivec3(1, 2, 3))").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "notEqual(flags, flags)").booleanReturn);
    }

    @Test
    void mismatchedSizesStayRefused() {
        assertThrows(Exception.class,
                () -> evaluate(VectorType.B_VEC3, "equal(sunVec, vec2(1.0, 2.0))"));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.B_VEC2, "notEqual(cell, ivec2(1, 2))"));
    }
}
