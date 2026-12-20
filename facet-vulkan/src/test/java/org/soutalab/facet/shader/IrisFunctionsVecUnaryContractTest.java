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
 * The GLSL angle/trigonometric and exponential unary functions
 * (radians/degrees/sin/cos/tan/asin/acos/atan/sinh/cosh/tanh/
 * asinh/acosh/atanh/exp/log/exp2/log2/sqrt/inversesqrt, plus the
 * OptiFine torad/todeg/log10/exp10 spellings) were registered
 * scalar-float only, so a custom uniform written sin(vec3(...))
 * or sqrt(vec2(...)) failed to resolve and dropped, while the
 * neighbouring common unaries sign/frac/fract/round/trunc resolve
 * on vec2/3/4. GLSL defines these on genType component-wise.
 * These pins resolve and evaluate the vec forms through the real
 * parser + resolver.
 */
class IrisFunctionsVecUnaryContractTest {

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
    void trigonometricVecForms() throws Exception {
        Vector3f sin = (Vector3f) evaluate(VectorType.VEC3,
                "sin(vec3(0.0, 1.5707963, 3.1415927))").objectReturn;
        assertEquals(0.0f, sin.x, 1e-6f);
        assertEquals(1.0f, sin.y, 1e-6f);
        assertEquals(0.0f, sin.z, 1e-6f);

        Vector2f cos = (Vector2f) evaluate(VectorType.VEC2,
                "cos(vec2(0.0, 3.1415927))").objectReturn;
        assertEquals(1.0f, cos.x, 1e-6f);
        assertEquals(-1.0f, cos.y, 1e-6f);

        Vector4f tan = (Vector4f) evaluate(VectorType.VEC4,
                "tan(vec4(0.0, 0.7853982, -0.7853982, 0.0))").objectReturn;
        assertEquals(0.0f, tan.x, 1e-6f);
        assertEquals(1.0f, tan.y, 1e-5f);
        assertEquals(-1.0f, tan.z, 1e-5f);

        Vector2f asin = (Vector2f) evaluate(VectorType.VEC2,
                "asin(vec2(0.0, 1.0))").objectReturn;
        assertEquals(0.0f, asin.x, 1e-6f);
        assertEquals((float) (Math.PI / 2), asin.y, 1e-6f);

        Vector2f acos = (Vector2f) evaluate(VectorType.VEC2,
                "acos(vec2(1.0, -1.0))").objectReturn;
        assertEquals(0.0f, acos.x, 1e-6f);
        assertEquals((float) Math.PI, acos.y, 1e-6f);

        // One-argument atan is the genType form; the two-argument
        // atan(y, x) vec form already resolved and must keep working.
        Vector2f atan = (Vector2f) evaluate(VectorType.VEC2,
                "atan(vec2(0.0, 1.0))").objectReturn;
        assertEquals(0.0f, atan.x, 1e-6f);
        assertEquals((float) (Math.PI / 4), atan.y, 1e-6f);
        Vector2f atan2 = (Vector2f) evaluate(VectorType.VEC2,
                "atan(vec2(1.0, 0.0), vec2(0.0, 1.0))").objectReturn;
        assertEquals((float) (Math.PI / 2), atan2.x, 1e-6f);
        assertEquals(0.0f, atan2.y, 1e-6f);
    }

    @Test
    void angleAndHyperbolicVecForms() throws Exception {
        Vector2f radians = (Vector2f) evaluate(VectorType.VEC2,
                "radians(vec2(180.0, 90.0))").objectReturn;
        assertEquals((float) Math.PI, radians.x, 1e-6f);
        assertEquals((float) (Math.PI / 2), radians.y, 1e-6f);

        Vector2f degrees = (Vector2f) evaluate(VectorType.VEC2,
                "degrees(vec2(3.1415927, 1.5707963))").objectReturn;
        assertEquals(180.0f, degrees.x, 1e-4f);
        assertEquals(90.0f, degrees.y, 1e-4f);

        Vector2f torad = (Vector2f) evaluate(VectorType.VEC2,
                "torad(vec2(180.0, 0.0))").objectReturn;
        assertEquals((float) Math.PI, torad.x, 1e-6f);
        Vector2f todeg = (Vector2f) evaluate(VectorType.VEC2,
                "todeg(vec2(3.1415927, 0.0))").objectReturn;
        assertEquals(180.0f, todeg.x, 1e-4f);

        Vector3f sinh = (Vector3f) evaluate(VectorType.VEC3,
                "sinh(vec3(0.0, 1.0, -1.0))").objectReturn;
        assertEquals(0.0f, sinh.x, 1e-6f);
        assertEquals((float) Math.sinh(1.0), sinh.y, 1e-6f);
        assertEquals((float) Math.sinh(-1.0), sinh.z, 1e-6f);

        Vector2f cosh = (Vector2f) evaluate(VectorType.VEC2,
                "cosh(vec2(0.0, 1.0))").objectReturn;
        assertEquals(1.0f, cosh.x, 1e-6f);
        assertEquals((float) Math.cosh(1.0), cosh.y, 1e-6f);

        Vector2f tanh = (Vector2f) evaluate(VectorType.VEC2,
                "tanh(vec2(0.0, 1.0))").objectReturn;
        assertEquals(0.0f, tanh.x, 1e-6f);
        assertEquals((float) Math.tanh(1.0), tanh.y, 1e-6f);

        Vector2f asinh = (Vector2f) evaluate(VectorType.VEC2,
                "asinh(vec2(0.0, 1.0))").objectReturn;
        assertEquals(0.0f, asinh.x, 1e-6f);
        assertEquals(0.8813736f, asinh.y, 1e-6f);

        Vector2f acosh = (Vector2f) evaluate(VectorType.VEC2,
                "acosh(vec2(1.0, 2.0))").objectReturn;
        assertEquals(0.0f, acosh.x, 1e-6f);
        assertEquals(1.3169579f, acosh.y, 1e-6f);

        Vector2f atanh = (Vector2f) evaluate(VectorType.VEC2,
                "atanh(vec2(0.0, 0.5))").objectReturn;
        assertEquals(0.0f, atanh.x, 1e-6f);
        assertEquals(0.5493061f, atanh.y, 1e-6f);
    }

    @Test
    void exponentialVecForms() throws Exception {
        Vector2f exp = (Vector2f) evaluate(VectorType.VEC2,
                "exp(vec2(0.0, 1.0))").objectReturn;
        assertEquals(1.0f, exp.x, 1e-6f);
        assertEquals((float) Math.E, exp.y, 1e-6f);

        Vector2f log = (Vector2f) evaluate(VectorType.VEC2,
                "log(vec2(1.0, 2.7182818))").objectReturn;
        assertEquals(0.0f, log.x, 1e-6f);
        assertEquals(1.0f, log.y, 1e-6f);

        Vector3f exp2 = (Vector3f) evaluate(VectorType.VEC3,
                "exp2(vec3(0.0, 1.0, 3.0))").objectReturn;
        assertEquals(1.0f, exp2.x, 1e-6f);
        assertEquals(2.0f, exp2.y, 1e-6f);
        assertEquals(8.0f, exp2.z, 1e-6f);

        Vector2f log2 = (Vector2f) evaluate(VectorType.VEC2,
                "log2(vec2(1.0, 8.0))").objectReturn;
        assertEquals(0.0f, log2.x, 1e-6f);
        assertEquals(3.0f, log2.y, 1e-6f);

        Vector4f sqrt = (Vector4f) evaluate(VectorType.VEC4,
                "sqrt(vec4(0.0, 1.0, 4.0, 9.0))").objectReturn;
        assertEquals(0.0f, sqrt.x, 1e-6f);
        assertEquals(1.0f, sqrt.y, 1e-6f);
        assertEquals(2.0f, sqrt.z, 1e-6f);
        assertEquals(3.0f, sqrt.w, 1e-6f);

        Vector2f inversesqrt = (Vector2f) evaluate(VectorType.VEC2,
                "inversesqrt(vec2(1.0, 4.0))").objectReturn;
        assertEquals(1.0f, inversesqrt.x, 1e-6f);
        assertEquals(0.5f, inversesqrt.y, 1e-6f);

        Vector2f log10 = (Vector2f) evaluate(VectorType.VEC2,
                "log10(vec2(1.0, 100.0))").objectReturn;
        assertEquals(0.0f, log10.x, 1e-6f);
        assertEquals(2.0f, log10.y, 1e-6f);

        Vector2f exp10 = (Vector2f) evaluate(VectorType.VEC2,
                "exp10(vec2(0.0, 2.0))").objectReturn;
        assertEquals(1.0f, exp10.x, 1e-6f);
        assertEquals(100.0f, exp10.y, 1e-4f);
    }

    @Test
    void scalarFormsAndFreshness() throws Exception {
        assertEquals(1.0f, evaluate(Type.Float, "sin(1.5707963)").floatReturn, 1e-6f);
        assertEquals(3.0f, evaluate(Type.Float, "sqrt(9.0)").floatReturn, 1e-6f);
        assertEquals(1.0f, evaluate(Type.Float, "log(2.7182818)").floatReturn, 1e-6f);

        // Nested siblings must not share the result vector.
        Vector2f first = (Vector2f) evaluate(VectorType.VEC2,
                "sin(vec2(0.0, 1.5707963))").objectReturn;
        Vector2f second = (Vector2f) evaluate(VectorType.VEC2,
                "sin(vec2(3.1415927, 0.0))").objectReturn;
        assertNotSame(first, second);
        assertEquals(1.0f, first.y, 1e-6f);
        assertEquals(0.0f, second.y, 1e-6f);
    }
}
