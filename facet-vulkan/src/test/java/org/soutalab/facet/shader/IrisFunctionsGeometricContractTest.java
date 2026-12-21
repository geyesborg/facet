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
 * The GLSL geometric functions length/distance/dot/cross/normalize/
 * faceforward/reflect/refract were not registered at all (the
 * geometric block in IrisFunctions was an empty TODO), so a custom
 * uniform written normalize(vec3(...)) or dot(vec3(...), vec3(...))
 * failed to resolve and the whole uniform dropped, while the
 * neighbouring common functions (mix/step/clamp/min/max) resolve on
 * vec2/3/4. GLSL defines these on genType (float and vec2/3/4;
 * cross is vec3 only). These pins resolve and evaluate each form
 * through the real parser + resolver.
 */
class IrisFunctionsGeometricContractTest {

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
    void lengthDistanceAndDot() throws Exception {
        assertEquals(5.0f, evaluate(Type.Float, "length(vec2(3.0, 4.0))").floatReturn, 1e-6f);
        assertEquals(13.0f, evaluate(Type.Float, "length(vec3(3.0, 4.0, 12.0))").floatReturn, 1e-6f);
        assertEquals(3.0f, evaluate(Type.Float, "length(vec4(1.0, 2.0, 2.0, 0.0))").floatReturn, 1e-6f);
        assertEquals(2.5f, evaluate(Type.Float, "length(-2.5)").floatReturn, 1e-6f);

        assertEquals(5.0f, evaluate(Type.Float,
                "distance(vec2(1.0, 1.0), vec2(4.0, 5.0))").floatReturn, 1e-6f);
        assertEquals(3.0f, evaluate(Type.Float, "distance(1.0, 4.0)").floatReturn, 1e-6f);

        assertEquals(32.0f, evaluate(Type.Float,
                "dot(vec3(1.0, 2.0, 3.0), vec3(4.0, 5.0, 6.0))").floatReturn, 1e-6f);
        assertEquals(0.0f, evaluate(Type.Float,
                "dot(vec2(1.0, 0.0), vec2(0.0, 1.0))").floatReturn, 1e-6f);
        assertEquals(6.0f, evaluate(Type.Float, "dot(2.0, 3.0)").floatReturn, 1e-6f);
    }

    @Test
    void crossIsVec3() throws Exception {
        Vector3f cross = (Vector3f) evaluate(VectorType.VEC3,
                "cross(vec3(1.0, 0.0, 0.0), vec3(0.0, 1.0, 0.0))").objectReturn;
        assertEquals(0.0f, cross.x, 1e-6f);
        assertEquals(0.0f, cross.y, 1e-6f);
        assertEquals(1.0f, cross.z, 1e-6f);

        Vector3f general = (Vector3f) evaluate(VectorType.VEC3,
                "cross(vec3(2.0, 3.0, 4.0), vec3(5.0, 6.0, 7.0))").objectReturn;
        assertEquals(-3.0f, general.x, 1e-6f);
        assertEquals(6.0f, general.y, 1e-6f);
        assertEquals(-3.0f, general.z, 1e-6f);
    }

    @Test
    void normalizeForms() throws Exception {
        Vector2f normalized = (Vector2f) evaluate(VectorType.VEC2,
                "normalize(vec2(3.0, 4.0))").objectReturn;
        assertEquals(0.6f, normalized.x, 1e-6f);
        assertEquals(0.8f, normalized.y, 1e-6f);

        Vector4f normalized4 = (Vector4f) evaluate(VectorType.VEC4,
                "normalize(vec4(0.0, 0.0, 0.0, -2.0))").objectReturn;
        assertEquals(0.0f, normalized4.x, 1e-6f);
        assertEquals(-1.0f, normalized4.w, 1e-6f);

        // GLSL leaves normalize(0) undefined; the zero vector reads
        // back as zero instead of NaN into the per-frame uniform.
        Vector3f zero = (Vector3f) evaluate(VectorType.VEC3,
                "normalize(vec3(0.0, 0.0, 0.0))").objectReturn;
        assertEquals(0.0f, zero.x, 1e-6f);
        assertEquals(0.0f, zero.y, 1e-6f);
        assertEquals(0.0f, zero.z, 1e-6f);

        assertEquals(-1.0f, evaluate(Type.Float, "normalize(-2.5)").floatReturn, 1e-6f);
        assertEquals(0.0f, evaluate(Type.Float, "normalize(0.0)").floatReturn, 1e-6f);
    }

    @Test
    void faceforwardReflectAndRefract() throws Exception {
        // dot(Nref, I) < 0 keeps N; otherwise N flips.
        Vector3f kept = (Vector3f) evaluate(VectorType.VEC3,
                "faceforward(vec3(0.0, 1.0, 0.0), vec3(0.0, -1.0, 0.0), vec3(0.0, 1.0, 0.0))").objectReturn;
        assertEquals(1.0f, kept.y, 1e-6f);
        Vector3f flipped = (Vector3f) evaluate(VectorType.VEC3,
                "faceforward(vec3(0.0, 1.0, 0.0), vec3(0.0, 1.0, 0.0), vec3(0.0, 1.0, 0.0))").objectReturn;
        assertEquals(-1.0f, flipped.y, 1e-6f);

        // Reflecting (1, -1) about the up normal gives (1, 1).
        Vector2f reflected = (Vector2f) evaluate(VectorType.VEC2,
                "reflect(vec2(1.0, -1.0), vec2(0.0, 1.0))").objectReturn;
        assertEquals(1.0f, reflected.x, 1e-6f);
        assertEquals(1.0f, reflected.y, 1e-6f);

        // Head-on refraction keeps the direction scaled by eta's
        // geometry: I = (0, -1), N = (0, 1), eta = 0.5 -> (0, -1).
        Vector2f refracted = (Vector2f) evaluate(VectorType.VEC2,
                "refract(vec2(0.0, -1.0), vec2(0.0, 1.0), 0.5)").objectReturn;
        assertEquals(0.0f, refracted.x, 1e-6f);
        assertEquals(-1.0f, refracted.y, 1e-6f);

        // Total internal reflection (k < 0) is the zero vector.
        Vector2f tir = (Vector2f) evaluate(VectorType.VEC2,
                "refract(normalize(vec2(1.0, -0.1)), vec2(0.0, 1.0), 2.0)").objectReturn;
        assertEquals(0.0f, tir.x, 1e-6f);
        assertEquals(0.0f, tir.y, 1e-6f);
    }

    @Test
    void nestedSiblingsDoNotShareAResult() throws Exception {
        Vector2f nested = (Vector2f) evaluate(VectorType.VEC2,
                "min(normalize(vec2(3.0, 4.0)), normalize(vec2(4.0, 3.0)))").objectReturn;
        assertEquals(0.6f, nested.x, 1e-6f);
        assertEquals(0.6f, nested.y, 1e-6f);

        Object first = evaluate(VectorType.VEC3,
                "cross(vec3(1.0, 0.0, 0.0), vec3(0.0, 1.0, 0.0))").objectReturn;
        Object second = evaluate(VectorType.VEC3,
                "cross(vec3(1.0, 0.0, 0.0), vec3(0.0, 1.0, 0.0))").objectReturn;
        assertNotSame(first, second);
    }
}
