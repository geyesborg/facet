package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * GLSL fma(genType, genType, genType) was unregistered in
 * IrisFunctions, so a custom uniform using fma(a, b, c) or
 * fma(vec3(...), ...) failed to resolve and dropped, while the
 * neighbouring mix/clamp/smoothstep resolve scalar and vec2/3/4
 * forms. These pins resolve and evaluate the scalar and vector
 * forms through the real parser + resolver.
 */
class IrisFunctionsFmaContractTest {

    private static final FunctionContext NO_VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            return null;
        }

        @Override
        public boolean hasVariable(String name) {
            return false;
        }
    };

    private static FunctionReturn evaluate(Type targetType, String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null, true);
        Expression expression = resolver.resolveExpression(targetType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(NO_VARIABLES, functionReturn);
        return functionReturn;
    }

    @Test
    void scalarForm() throws Exception {
        assertEquals(10.0f, evaluate(Type.Float, "fma(2.0, 3.0, 4.0)").floatReturn, 0.0f);
        assertEquals(4.0f, evaluate(Type.Float, "fma(-2.0, 3.0, 10.0)").floatReturn, 0.0f);
        assertEquals(0.5f, evaluate(Type.Float, "fma(0.5, 0.5, 0.25)").floatReturn, 0.0f);
    }

    @Test
    void vecForms() throws Exception {
        Vector2f v2 = (Vector2f) evaluate(VectorType.VEC2,
                "fma(vec2(2.0, -1.0), vec2(3.0, 4.0), vec2(1.0, 10.0))").objectReturn;
        assertEquals(7.0f, v2.x, 0.0f);
        assertEquals(6.0f, v2.y, 0.0f);

        Vector3f v3 = (Vector3f) evaluate(VectorType.VEC3,
                "fma(vec3(1.0, 2.0, 3.0), vec3(4.0, 5.0, 6.0), vec3(0.5, 0.5, 0.5))").objectReturn;
        assertEquals(4.5f, v3.x, 0.0f);
        assertEquals(10.5f, v3.y, 0.0f);
        assertEquals(18.5f, v3.z, 0.0f);

        Vector4f v4 = (Vector4f) evaluate(VectorType.VEC4,
                "fma(vec4(0.0, 1.0, -2.0, 3.0), vec4(9.0, 9.0, 9.0, 9.0), vec4(1.0, 1.0, 1.0, 1.0))").objectReturn;
        assertEquals(1.0f, v4.x, 0.0f);
        assertEquals(10.0f, v4.y, 0.0f);
        assertEquals(-17.0f, v4.z, 0.0f);
        assertEquals(28.0f, v4.w, 0.0f);
    }

    @Test
    void neighboursAndFreshness() throws Exception {
        assertEquals(2.5f, evaluate(Type.Float, "mix(2.0, 4.0, 0.25)").floatReturn, 0.0f);
        assertEquals(3.0f, evaluate(Type.Float, "clamp(5.0, 1.0, 3.0)").floatReturn, 0.0f);

        Object first = evaluate(VectorType.VEC3,
                "fma(vec3(1.0, 1.0, 1.0), vec3(2.0, 2.0, 2.0), vec3(3.0, 3.0, 3.0))").objectReturn;
        Object second = evaluate(VectorType.VEC3,
                "fma(vec3(0.0, 0.0, 0.0), vec3(2.0, 2.0, 2.0), vec3(3.0, 3.0, 3.0))").objectReturn;
        assertNotSame(first, second);
        assertEquals(5.0f, ((Vector3f) first).x, 0.0f);
        assertEquals(3.0f, ((Vector3f) second).x, 0.0f);
    }
}
