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
 * Mixed and truncating float-vector constructor forms in custom uniform
 * expressions. Only the exact-arity and single-scalar splat forms were
 * registered, so GLSL-legal shapes packs write - vec4(sunPosition, 0.0),
 * vec4(vec2, vec2), vec3(vec4) - failed to resolve and the whole uniform
 * was dropped. These pins resolve and evaluate each shape through the real
 * parser + resolver, including the neighbour cases: the exact-arity and
 * splat forms are unchanged, and shapes that never reach the result size
 * or that pass arguments beyond the completing one still drop.
 */
class IrisFunctionsMixedVectorConstructorContractTest {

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

    private static FunctionReturn evaluate(Type targetType, String source) throws Exception {
        return evaluate(targetType, source, Map.of());
    }

    private static void assertVec4(float x, float y, float z, float w, Object vector) {
        Vector4f v = (Vector4f) vector;
        assertEquals(x, v.x, 1e-6f);
        assertEquals(y, v.y, 1e-6f);
        assertEquals(z, v.z, 1e-6f);
        assertEquals(w, v.w, 1e-6f);
    }

    @Test
    void vectorThenScalarAndScalarThenVector() throws Exception {
        // The form packs write: vec4(sunPosition, 0.0).
        Map<String, ConstantExpression> variables = Map.of(
                "sunPosition", constant(VectorType.VEC3, new Vector3f(0.25f, 0.5f, 1.0f)));
        assertVec4(0.25f, 0.5f, 1.0f, 0.0f,
                evaluate(VectorType.VEC4, "vec4(sunPosition, 0.0)", variables).objectReturn);

        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(1.0, vec3(2.0, 3.0, 4.0))").objectReturn);
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(vec3(1.0, 2.0, 3.0), 4.0)").objectReturn);
    }

    @Test
    void vectorPairsAndMiddlePlacements() throws Exception {
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(vec2(1.0, 2.0), vec2(3.0, 4.0))").objectReturn);
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(vec2(1.0, 2.0), 3.0, 4.0)").objectReturn);
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(1.0, vec2(2.0, 3.0), 4.0)").objectReturn);

        Map<String, ConstantExpression> variables = Map.of(
                "screenPos", constant(VectorType.VEC2, new Vector2f(7.0f, 8.0f)));
        assertVec4(7.0f, 8.0f, 0.0f, 1.0f,
                evaluate(VectorType.VEC4, "vec4(screenPos, 0.0, 1.0)", variables).objectReturn);
    }

    @Test
    void lastArgumentTruncates() throws Exception {
        // vec4(vec3, vec2): only the first component of the vec2 fits.
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(vec3(1.0, 2.0, 3.0), vec2(4.0, 9.0))").objectReturn);
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(1.0, 2.0, 3.0, vec4(4.0, 9.0, 9.0, 9.0))").objectReturn);

        Vector3f truncated3 = (Vector3f) evaluate(VectorType.VEC3,
                "vec3(vec4(1.0, 2.0, 3.0, 4.0))").objectReturn;
        assertEquals(1.0f, truncated3.x, 1e-6f);
        assertEquals(2.0f, truncated3.y, 1e-6f);
        assertEquals(3.0f, truncated3.z, 1e-6f);

        Vector2f truncated2 = (Vector2f) evaluate(VectorType.VEC2,
                "vec2(vec4(5.0, 6.0, 7.0, 8.0))").objectReturn;
        assertEquals(5.0f, truncated2.x, 1e-6f);
        assertEquals(6.0f, truncated2.y, 1e-6f);
    }

    @Test
    void sameSizeCopyResolves() throws Exception {
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(vec4(1.0, 2.0, 3.0, 4.0))").objectReturn);
    }

    @Test
    void intLiteralsFillScalarSlotsViaImplicitCast() throws Exception {
        assertVec4(1.0f, 2.0f, 3.0f, 0.0f,
                evaluate(VectorType.VEC4, "vec4(vec3(1.0, 2.0, 3.0), 0)").objectReturn);
        Vector3f v = (Vector3f) evaluate(VectorType.VEC3, "vec3(vec2(1, 2), 3)").objectReturn;
        assertEquals(1.0f, v.x, 1e-6f);
        assertEquals(2.0f, v.y, 1e-6f);
        assertEquals(3.0f, v.z, 1e-6f);
    }

    @Test
    void exactArityAndSplatFormsAreUnchanged() throws Exception {
        assertVec4(1.0f, 2.0f, 3.0f, 4.0f,
                evaluate(VectorType.VEC4, "vec4(1.0, 2.0, 3.0, 4.0)").objectReturn);
        assertVec4(0.5f, 0.5f, 0.5f, 0.5f,
                evaluate(VectorType.VEC4, "vec4(0.5)").objectReturn);

        Vector3f exact3 = (Vector3f) evaluate(VectorType.VEC3, "vec3(1, 2, 3)").objectReturn;
        assertEquals(2.0f, exact3.y, 1e-6f);

        Vector2f splat2 = (Vector2f) evaluate(VectorType.VEC2, "vec2(0.25)").objectReturn;
        assertEquals(0.25f, splat2.x, 1e-6f);
        assertEquals(0.25f, splat2.y, 1e-6f);
    }

    @Test
    void wrongTotalComponentCountsStillDrop() throws Exception {
        // Never reach the result size.
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC4, "vec4(vec3(1.0, 2.0, 3.0))"));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC3, "vec3(vec2(1.0, 2.0))"));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC4, "vec4(vec2(1.0, 2.0))"));

        // Completing argument is not last: extra arguments are an error in GLSL.
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC4, "vec4(vec3(1.0, 2.0, 3.0), vec2(4.0, 5.0), 6.0)"));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC4, "vec4(vec2(1.0, 2.0), vec2(3.0, 4.0), vec2(5.0, 6.0))"));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC2, "vec2(1.0, 2.0, 3.0)"));
    }
}
