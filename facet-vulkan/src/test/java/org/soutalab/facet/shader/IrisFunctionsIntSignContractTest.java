package org.soutalab.facet.shader;

import org.joml.Vector2i;
import org.joml.Vector3i;
import org.joml.Vector4i;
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
 * GLSL sign(genIType) was unregistered in IrisFunctions: sign and
 * signum were float-only while the neighbouring int common
 * functions (abs/min/max/clamp/mod/step) register scalar-int and
 * ivec2/3/4 forms, so a custom uniform written sign(ivec3(...))
 * failed to resolve and dropped, and sign(intVar) only resolved
 * through the float overload. These pins resolve and evaluate the
 * int forms through the real parser + resolver, with the float
 * forms as neighbours.
 */
class IrisFunctionsIntSignContractTest {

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
    void scalarIntSign() throws Exception {
        assertEquals(-1, evaluate(Type.Int, "sign(-42)").intReturn);
        assertEquals(0, evaluate(Type.Int, "sign(0)").intReturn);
        assertEquals(1, evaluate(Type.Int, "sign(7)").intReturn);
        // Extremes keep their sign; no negation is involved.
        assertEquals(-1, evaluate(Type.Int, "sign(-2147483647 - 1)").intReturn);
        assertEquals(1, evaluate(Type.Int, "sign(2147483647)").intReturn);
    }

    @Test
    void ivecSignForms() throws Exception {
        Vector2i v2 = (Vector2i) evaluate(VectorType.I_VEC2,
                "sign(ivec2(-3, 5))").objectReturn;
        assertEquals(-1, v2.x);
        assertEquals(1, v2.y);

        Vector3i v3 = (Vector3i) evaluate(VectorType.I_VEC3,
                "sign(ivec3(-1, 0, 240))").objectReturn;
        assertEquals(-1, v3.x);
        assertEquals(0, v3.y);
        assertEquals(1, v3.z);

        Vector4i v4 = (Vector4i) evaluate(VectorType.I_VEC4,
                "sign(ivec4(0, -9, 9, -2147483647 - 1))").objectReturn;
        assertEquals(0, v4.x);
        assertEquals(-1, v4.y);
        assertEquals(1, v4.z);
        assertEquals(-1, v4.w);
    }

    @Test
    void floatNeighboursAndFreshness() throws Exception {
        assertEquals(-1.0f, evaluate(Type.Float, "sign(-2.5)").floatReturn, 0.0f);
        assertEquals(0.0f, evaluate(Type.Float, "sign(0.0)").floatReturn, 0.0f);
        assertEquals(1.0f, evaluate(Type.Float, "signum(2.5)").floatReturn, 0.0f);
        // Neighbouring int common function still resolves.
        assertEquals(5, evaluate(Type.Int, "abs(-5)").intReturn);

        // Nested siblings must not share the result vector.
        Vector3i first = (Vector3i) evaluate(VectorType.I_VEC3,
                "sign(ivec3(-1, 0, 1))").objectReturn;
        Vector3i second = (Vector3i) evaluate(VectorType.I_VEC3,
                "sign(ivec3(1, 1, -1))").objectReturn;
        assertNotSame(first, second);
        assertEquals(-1, first.x);
        assertEquals(1, second.x);
    }
}
