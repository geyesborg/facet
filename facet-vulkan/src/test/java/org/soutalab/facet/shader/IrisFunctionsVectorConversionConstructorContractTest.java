package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.joml.Vector4i;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL cross-type vector conversion constructors in custom uniform
 * expressions: vec3(ivec3), ivec3(vec3), vec3(bvec3), bvec3(vec3),
 * ivec3(bvec3) and bvec3(ivec3), including truncating larger-source
 * forms such as vec2(ivec4). Only same-type mixed/truncating forms
 * were registered, so a custom uniform written with a conversion
 * constructor failed to resolve and the whole uniform was dropped.
 * Conversion semantics match the scalar cast constructors: float to
 * int truncates toward zero, bool converts to 1/0, and a numeric
 * component converts to bool when it is non-zero. Under-filled forms
 * (vec4(ivec2)) stay unregistered and fail closed, matching GLSL.
 */
class IrisFunctionsVectorConversionConstructorContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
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

    private static Map<String, ConstantExpression> vars() {
        return Map.of(
                "f2", constant(VectorType.VEC2, new Vector2f(1.9f, -2.9f)),
                "f3", constant(VectorType.VEC3, new Vector3f(1.9f, -2.9f, 0.0f)),
                "f4", constant(VectorType.VEC4, new Vector4f(1.9f, -2.9f, 0.0f, 4.5f)),
                "i2", constant(VectorType.I_VEC2, new Vector2i(1, -2)),
                "i3", constant(VectorType.I_VEC3, new Vector3i(1, -2, 0)),
                "i4", constant(VectorType.I_VEC4, new Vector4i(1, -2, 0, 4)),
                "b2", constant(VectorType.B_VEC2, new boolean[]{true, false}),
                "b3", constant(VectorType.B_VEC3, new boolean[]{true, false, true}),
                "b4", constant(VectorType.B_VEC4, new boolean[]{true, false, true, false}));
    }

    @Test
    void floatIntConversionsResolve() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        Vector3f fromInt = (Vector3f) evaluate(VectorType.VEC3, "vec3(i3)", variables).objectReturn;
        assertEquals(1.0f, fromInt.x, 1e-6f);
        assertEquals(-2.0f, fromInt.y, 1e-6f);
        assertEquals(0.0f, fromInt.z, 1e-6f);

        // Float to int truncates toward zero, as int() does.
        Vector3i fromFloat = (Vector3i) evaluate(VectorType.I_VEC3, "ivec3(f3)", variables).objectReturn;
        assertEquals(1, fromFloat.x);
        assertEquals(-2, fromFloat.y);
        assertEquals(0, fromFloat.z);

        Vector4f four = (Vector4f) evaluate(VectorType.VEC4, "vec4(i4)", variables).objectReturn;
        assertEquals(4.0f, four.w, 1e-6f);
        Vector2i two = (Vector2i) evaluate(VectorType.I_VEC2, "ivec2(f2)", variables).objectReturn;
        assertEquals(1, two.x);
        assertEquals(-2, two.y);
    }

    @Test
    void boolConversionsResolve() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        Vector3f fromBool = (Vector3f) evaluate(VectorType.VEC3, "vec3(b3)", variables).objectReturn;
        assertEquals(1.0f, fromBool.x, 1e-6f);
        assertEquals(0.0f, fromBool.y, 1e-6f);
        assertEquals(1.0f, fromBool.z, 1e-6f);

        Vector3i intFromBool = (Vector3i) evaluate(VectorType.I_VEC3, "ivec3(b3)", variables).objectReturn;
        assertEquals(1, intFromBool.x);
        assertEquals(0, intFromBool.y);
        assertEquals(1, intFromBool.z);

        // Numeric to bool is the non-zero test bool() uses.
        assertArrayEquals(new boolean[]{true, true, false},
                (boolean[]) evaluate(VectorType.B_VEC3, "bvec3(f3)", variables).objectReturn);
        assertArrayEquals(new boolean[]{true, true, false},
                (boolean[]) evaluate(VectorType.B_VEC3, "bvec3(i3)", variables).objectReturn);
        assertArrayEquals(new boolean[]{true, true},
                (boolean[]) evaluate(VectorType.B_VEC2, "bvec2(i2)", variables).objectReturn);
    }

    @Test
    void truncatingConversionsResolve() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        Vector2f truncated = (Vector2f) evaluate(VectorType.VEC2, "vec2(i4)", variables).objectReturn;
        assertEquals(1.0f, truncated.x, 1e-6f);
        assertEquals(-2.0f, truncated.y, 1e-6f);

        Vector3i truncatedInt = (Vector3i) evaluate(VectorType.I_VEC3, "ivec3(f4)", variables).objectReturn;
        assertEquals(1, truncatedInt.x);
        assertEquals(-2, truncatedInt.y);
        assertEquals(0, truncatedInt.z);

        assertArrayEquals(new boolean[]{true, true, false},
                (boolean[]) evaluate(VectorType.B_VEC3, "bvec3(i4)", variables).objectReturn);
        Vector2f fromBool4 = (Vector2f) evaluate(VectorType.VEC2, "vec2(b4)", variables).objectReturn;
        assertEquals(1.0f, fromBool4.x, 1e-6f);
        assertEquals(0.0f, fromBool4.y, 1e-6f);
    }

    @Test
    void nestedConstructorSourcesCompose() throws Exception {
        Vector3f nested = (Vector3f) evaluate(VectorType.VEC3, "vec3(ivec3(1, 2, 3))", vars()).objectReturn;
        assertEquals(1.0f, nested.x, 1e-6f);
        assertEquals(2.0f, nested.y, 1e-6f);
        assertEquals(3.0f, nested.z, 1e-6f);

        Vector3i nestedInt = (Vector3i) evaluate(VectorType.I_VEC3,
                "ivec3(vec3(1.9, -2.9, 3.5))", vars()).objectReturn;
        assertEquals(1, nestedInt.x);
        assertEquals(-2, nestedInt.y);
        assertEquals(3, nestedInt.z);
    }

    @Test
    void neighboursAndUnderFilledForms() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        // Same-type forms and exact-arity constructors are unchanged.
        Vector3f same = (Vector3f) evaluate(VectorType.VEC3, "vec3(f4)", variables).objectReturn;
        assertEquals(1.9f, same.x, 1e-6f);
        Vector3f exact = (Vector3f) evaluate(VectorType.VEC3, "vec3(1.0, 2.0, 3.0)", variables).objectReturn;
        assertEquals(3.0f, exact.z, 1e-6f);

        // Under-filled single-argument forms stay unregistered.
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC4, "vec4(i2)", variables));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.I_VEC3, "ivec3(b2)", variables));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.B_VEC4, "bvec4(f3)", variables));
    }
}
