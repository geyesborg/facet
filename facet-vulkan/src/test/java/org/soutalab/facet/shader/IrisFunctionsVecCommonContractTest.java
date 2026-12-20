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

/**
 * The GLSL common functions are component-wise on vectors, and
 * abs/floor/ceil already resolve on vec2/3/4 custom uniforms.
 * sign/signum/frac/fract/round/trunc were registered scalar-float
 * only, so sign(vec3(...)) or fract(vec2(...)) failed to resolve
 * and the whole custom uniform dropped. These pins resolve and
 * evaluate the vector forms through the real parser + resolver,
 * with the scalar semantics (half-up round, fract of a negative)
 * carried per component.
 */
class IrisFunctionsVecCommonContractTest {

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
    void signAndSignumVectorForms() throws Exception {
        Vector3f sign = (Vector3f) evaluate(VectorType.VEC3,
                "sign(vec3(-2.5, 0.0, 3.0))").objectReturn;
        assertEquals(-1.0f, sign.x, 1e-6f);
        assertEquals(0.0f, sign.y, 1e-6f);
        assertEquals(1.0f, sign.z, 1e-6f);

        Vector2f signum = (Vector2f) evaluate(VectorType.VEC2,
                "signum(vec2(0.25, -0.25))").objectReturn;
        assertEquals(1.0f, signum.x, 1e-6f);
        assertEquals(-1.0f, signum.y, 1e-6f);
    }

    @Test
    void fracAndFractVectorForms() throws Exception {
        Vector2f frac = (Vector2f) evaluate(VectorType.VEC2,
                "frac(vec2(1.25, -1.25))").objectReturn;
        assertEquals(0.25f, frac.x, 1e-6f);
        assertEquals(0.75f, frac.y, 1e-6f);

        Vector4f fract = (Vector4f) evaluate(VectorType.VEC4,
                "fract(vec4(0.5, 2.75, -0.5, 3.0))").objectReturn;
        assertEquals(0.5f, fract.x, 1e-6f);
        assertEquals(0.75f, fract.y, 1e-6f);
        assertEquals(0.5f, fract.z, 1e-6f);
        assertEquals(0.0f, fract.w, 1e-6f);
    }

    @Test
    void roundAndTruncVectorForms() throws Exception {
        Vector3f round = (Vector3f) evaluate(VectorType.VEC3,
                "round(vec3(1.5, 2.4, -1.5))").objectReturn;
        assertEquals(2.0f, round.x, 1e-6f);
        assertEquals(2.0f, round.y, 1e-6f);
        assertEquals(-1.0f, round.z, 1e-6f);

        Vector2f trunc = (Vector2f) evaluate(VectorType.VEC2,
                "trunc(vec2(1.9, -1.9))").objectReturn;
        assertEquals(1.0f, trunc.x, 1e-6f);
        assertEquals(-1.0f, trunc.y, 1e-6f);
    }

    @Test
    void nestedVectorFormsDoNotShareAResult() throws Exception {
        // A nested same-op sibling must not overwrite the outer
        // operand still being held (fresh result per evaluation).
        Vector2f nested = (Vector2f) evaluate(VectorType.VEC2,
                "sign(vec2(-1.0, 1.0)) + sign(vec2(1.0, -1.0))").objectReturn;
        assertEquals(0.0f, nested.x, 1e-6f);
        assertEquals(0.0f, nested.y, 1e-6f);
    }
}
