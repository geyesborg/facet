package org.soutalab.facet.shader;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL isnan/isinf(genType) were unregistered in IrisFunctions, so a
 * custom uniform guarding with isnan(x) or isnan(vec3(...)) failed to
 * resolve and dropped, while the neighbouring common functions
 * resolve scalar and vec2/3/4 forms. GLSL returns bool for a float
 * and bvec2/3/4 for a vec. These pins resolve and evaluate the
 * scalar and vector forms through the real parser + resolver.
 */
class IrisFunctionsIsNanIsInfContractTest {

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
    void scalarForms() throws Exception {
        // sqrt(-1) is NaN, 1/0 is +Inf, log(0) is -Inf.
        assertTrue(evaluate(Type.Boolean, "isnan(sqrt(-1.0))").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "isnan(1.5)").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "isnan(1.0 / 0.0)").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "isinf(1.0 / 0.0)").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "isinf(log(0.0))").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "isinf(-2.5)").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "isinf(sqrt(-1.0))").booleanReturn);
    }

    @Test
    void bvecForms() throws Exception {
        boolean[] v2 = (boolean[]) evaluate(VectorType.B_VEC2,
                "isnan(vec2(sqrt(-1.0), 0.0))").objectReturn;
        assertEquals(2, v2.length);
        assertTrue(v2[0]);
        assertFalse(v2[1]);

        boolean[] v3 = (boolean[]) evaluate(VectorType.B_VEC3,
                "isinf(vec3(1.0 / 0.0, 1.0, log(0.0)))").objectReturn;
        assertEquals(3, v3.length);
        assertTrue(v3[0]);
        assertFalse(v3[1]);
        assertTrue(v3[2]);

        boolean[] v4 = (boolean[]) evaluate(VectorType.B_VEC4,
                "isnan(vec4(0.0, sqrt(-1.0), 2.0, sqrt(-4.0)))").objectReturn;
        assertEquals(4, v4.length);
        assertFalse(v4[0]);
        assertTrue(v4[1]);
        assertFalse(v4[2]);
        assertTrue(v4[3]);
    }

    @Test
    void neighboursAndFreshness() throws Exception {
        // The guard idiom these exist for, plus unchanged neighbours.
        assertEquals(0.0f, evaluate(Type.Float,
                "if(isnan(sqrt(-1.0)), 0.0, 1.0)").floatReturn, 0.0f);
        assertEquals(1.0f, evaluate(Type.Float,
                "if(isinf(2.0), 0.0, 1.0)").floatReturn, 0.0f);
        assertEquals(3.0f, evaluate(Type.Float, "round(2.5)").floatReturn, 0.0f);

        // Nested siblings must not share the result array.
        boolean[] first = (boolean[]) evaluate(VectorType.B_VEC3,
                "isnan(vec3(sqrt(-1.0), 0.0, 0.0))").objectReturn;
        boolean[] second = (boolean[]) evaluate(VectorType.B_VEC3,
                "isnan(vec3(0.0, 0.0, 0.0))").objectReturn;
        assertNotSame(first, second);
        assertTrue(first[0]);
        assertFalse(second[0]);
    }
}
