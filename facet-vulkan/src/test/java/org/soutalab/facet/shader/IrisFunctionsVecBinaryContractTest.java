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
 * The binary float functions pow/atan/atan2/log/mod/fmod were
 * registered scalar-float only, while step/min/max already resolve on
 * vec2/3/4, so a custom uniform written pow(vec3(...), vec3(...))
 * failed to resolve and the whole uniform dropped. GLSL defines
 * pow/mod/atan(y, x) component-wise on genType (mod also takes a
 * float divisor); atan2/log(base, value)/fmod are the OptiFine names
 * Facet already registers scalar, so their vec forms follow the same
 * per-component scalar operation. These pins resolve and evaluate
 * each form through the real parser + resolver.
 */
class IrisFunctionsVecBinaryContractTest {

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
    void powVectorForms() throws Exception {
        Vector3f pow = (Vector3f) evaluate(VectorType.VEC3,
                "pow(vec3(2.0, 3.0, 4.0), vec3(2.0, 0.5, 0.0))").objectReturn;
        assertEquals(4.0f, pow.x, 1e-6f);
        assertEquals((float) Math.sqrt(3.0), pow.y, 1e-6f);
        assertEquals(1.0f, pow.z, 1e-6f);

        Vector2f pow2 = (Vector2f) evaluate(VectorType.VEC2,
                "pow(vec2(9.0, 0.25), vec2(0.5, -1.0))").objectReturn;
        assertEquals(3.0f, pow2.x, 1e-6f);
        assertEquals(4.0f, pow2.y, 1e-6f);

        Vector4f pow4 = (Vector4f) evaluate(VectorType.VEC4,
                "pow(vec4(1.0, 2.0, 3.0, 5.0), vec4(3.0, 3.0, 2.0, 1.0))").objectReturn;
        assertEquals(1.0f, pow4.x, 1e-6f);
        assertEquals(8.0f, pow4.y, 1e-6f);
        assertEquals(9.0f, pow4.z, 1e-6f);
        assertEquals(5.0f, pow4.w, 1e-6f);
    }

    @Test
    void atanAndAtan2VectorFormsKeepQuadrants() throws Exception {
        // atan(y, x): (1, 1) is pi/4, (1, -1) is 3pi/4 - the quadrant
        // comes from the x sign, per component.
        Vector2f atan = (Vector2f) evaluate(VectorType.VEC2,
                "atan(vec2(1.0, 1.0), vec2(1.0, -1.0))").objectReturn;
        assertEquals((float) (Math.PI / 4.0), atan.x, 1e-6f);
        assertEquals((float) (3.0 * Math.PI / 4.0), atan.y, 1e-6f);

        Vector3f atan2 = (Vector3f) evaluate(VectorType.VEC3,
                "atan2(vec3(0.0, -1.0, 1.0), vec3(1.0, 0.0, 0.0))").objectReturn;
        assertEquals(0.0f, atan2.x, 1e-6f);
        assertEquals((float) (-Math.PI / 2.0), atan2.y, 1e-6f);
        assertEquals((float) (Math.PI / 2.0), atan2.z, 1e-6f);
    }

    @Test
    void logWithVectorBaseAndValue() throws Exception {
        Vector2f log = (Vector2f) evaluate(VectorType.VEC2,
                "log(vec2(2.0, 10.0), vec2(8.0, 1000.0))").objectReturn;
        assertEquals(3.0f, log.x, 1e-6f);
        assertEquals(3.0f, log.y, 1e-6f);
    }

    @Test
    void modAndFmodVectorForms() throws Exception {
        // GLSL mod is a - b * floor(a / b): the result takes the
        // divisor's sign, so mod(-1, 2) is 1, not -1.
        Vector3f mod = (Vector3f) evaluate(VectorType.VEC3,
                "mod(vec3(-1.0, 5.5, 7.0), vec3(2.0, 2.0, 3.0))").objectReturn;
        assertEquals(1.0f, mod.x, 1e-6f);
        assertEquals(1.5f, mod.y, 1e-6f);
        assertEquals(1.0f, mod.z, 1e-6f);

        // GLSL mod(genType, float) beside the vec-vec form.
        Vector3f modScalar = (Vector3f) evaluate(VectorType.VEC3,
                "mod(vec3(-1.0, 5.5, 7.0), 2.0)").objectReturn;
        assertEquals(1.0f, modScalar.x, 1e-6f);
        assertEquals(1.5f, modScalar.y, 1e-6f);
        assertEquals(1.0f, modScalar.z, 1e-6f);

        Vector2f fmod = (Vector2f) evaluate(VectorType.VEC2,
                "fmod(vec2(-5.5, 5.5), vec2(2.0, 2.0))").objectReturn;
        assertEquals(0.5f, fmod.x, 1e-6f);
        assertEquals(1.5f, fmod.y, 1e-6f);
    }

    @Test
    void nestedSiblingsDoNotShareAResultAndScalarsUnchanged() throws Exception {
        Vector2f nested = (Vector2f) evaluate(VectorType.VEC2,
                "min(pow(vec2(2.0, 3.0), vec2(3.0, 2.0)), pow(vec2(4.0, 2.0), vec2(1.0, 3.0)))").objectReturn;
        assertEquals(4.0f, nested.x, 1e-6f);
        assertEquals(8.0f, nested.y, 1e-6f);

        Object first = evaluate(VectorType.VEC2, "pow(vec2(2.0, 3.0), vec2(2.0, 2.0))").objectReturn;
        Object second = evaluate(VectorType.VEC2, "pow(vec2(2.0, 3.0), vec2(2.0, 2.0))").objectReturn;
        assertNotSame(first, second);

        // Scalar forms keep their exact semantics beside the vec forms.
        assertEquals(8.0f, evaluate(Type.Float, "pow(2.0, 3.0)").floatReturn, 1e-6f);
        assertEquals(1.0f, evaluate(Type.Float, "mod(-1.0, 2.0)").floatReturn, 1e-6f);
        assertEquals((float) (Math.PI / 4.0),
                evaluate(Type.Float, "atan(1.0, 1.0)").floatReturn, 1e-6f);
    }
}
