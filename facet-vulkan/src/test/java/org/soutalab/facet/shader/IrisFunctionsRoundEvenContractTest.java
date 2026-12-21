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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL roundEven(genType) was unregistered in IrisFunctions while
 * the neighbouring common functions round/trunc/floor/ceil register
 * scalar-float and vec2/3/4 forms, so a custom uniform using
 * roundEven(2.5) or roundEven(vec3(...)) failed to resolve and
 * dropped. These pins resolve and evaluate the scalar and vector
 * forms through the real parser + resolver, with round's half-up
 * ties as the neighbour that must not change.
 */
class IrisFunctionsRoundEvenContractTest {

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
    void scalarTiesToEven() throws Exception {
        // Ties go to the even neighbour, in both directions.
        assertEquals(0.0f, evaluate(Type.Float, "roundEven(0.5)").floatReturn, 0.0f);
        assertEquals(2.0f, evaluate(Type.Float, "roundEven(1.5)").floatReturn, 0.0f);
        assertEquals(2.0f, evaluate(Type.Float, "roundEven(2.5)").floatReturn, 0.0f);
        assertEquals(4.0f, evaluate(Type.Float, "roundEven(3.5)").floatReturn, 0.0f);
        assertEquals(-2.0f, evaluate(Type.Float, "roundEven(-1.5)").floatReturn, 0.0f);
        assertEquals(-2.0f, evaluate(Type.Float, "roundEven(-2.5)").floatReturn, 0.0f);
        // Non-ties round to nearest as usual.
        assertEquals(3.0f, evaluate(Type.Float, "roundEven(2.6)").floatReturn, 0.0f);
        assertEquals(2.0f, evaluate(Type.Float, "roundEven(2.4)").floatReturn, 0.0f);
        assertEquals(-3.0f, evaluate(Type.Float, "roundEven(-2.6)").floatReturn, 0.0f);
        // Int target, like round/floor/ceil offer.
        assertEquals(2, evaluate(Type.Int, "roundEven(2.5)").intReturn);
        assertEquals(4, evaluate(Type.Int, "roundEven(3.5)").intReturn);
    }

    @Test
    void vecForms() throws Exception {
        Vector2f v2 = (Vector2f) evaluate(VectorType.VEC2,
                "roundEven(vec2(0.5, 1.5))").objectReturn;
        assertEquals(0.0f, v2.x, 0.0f);
        assertEquals(2.0f, v2.y, 0.0f);

        Vector3f v3 = (Vector3f) evaluate(VectorType.VEC3,
                "roundEven(vec3(2.5, -2.5, 3.5))").objectReturn;
        assertEquals(2.0f, v3.x, 0.0f);
        assertEquals(-2.0f, v3.y, 0.0f);
        assertEquals(4.0f, v3.z, 0.0f);

        Vector4f v4 = (Vector4f) evaluate(VectorType.VEC4,
                "roundEven(vec4(4.5, 5.5, -0.5, 2.4))").objectReturn;
        assertEquals(4.0f, v4.x, 0.0f);
        assertEquals(6.0f, v4.y, 0.0f);
        assertEquals(0.0f, v4.z, 0.0f);
        assertEquals(2.0f, v4.w, 0.0f);
    }

    @Test
    void neighboursAndFreshness() throws Exception {
        // round keeps its half-up ties; trunc/floor unchanged.
        assertEquals(3.0f, evaluate(Type.Float, "round(2.5)").floatReturn, 0.0f);
        assertEquals(-2.0f, evaluate(Type.Float, "round(-2.5)").floatReturn, 0.0f);
        assertEquals(2.0f, evaluate(Type.Float, "trunc(2.9)").floatReturn, 0.0f);
        assertEquals(-3.0f, evaluate(Type.Float, "floor(-2.1)").floatReturn, 0.0f);
        // Large values do not narrow through int range.
        assertTrue(evaluate(Type.Float, "roundEven(3000000000.0)").floatReturn > 2.0e9f);

        // Nested siblings must not share the result vector.
        Vector3f first = (Vector3f) evaluate(VectorType.VEC3,
                "roundEven(vec3(0.5, 1.5, 2.5))").objectReturn;
        Vector3f second = (Vector3f) evaluate(VectorType.VEC3,
                "roundEven(vec3(3.5, 3.5, 3.5))").objectReturn;
        assertNotSame(first, second);
        assertEquals(0.0f, first.x, 0.0f);
        assertEquals(4.0f, second.x, 0.0f);
    }
}
