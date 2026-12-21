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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL relational lessThan/greaterThan/lessThanEqual/
 * greaterThanEqual had no vec/ivec -> bvec forms in
 * IrisFunctions, and greaterThan/lessThanEqual/greaterThanEqual
 * were absent even scalar, so lessThan(vec3(...), vec3(...)) or
 * greaterThan(a, b) dropped the whole custom uniform while
 * equal/notEqual vec forms resolve. These pins resolve and
 * evaluate the scalar and vector forms through the real parser
 * + resolver.
 */
class IrisFunctionsRelationalContractTest {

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
        assertTrue(evaluate(Type.Boolean, "lessThan(1.0, 2.0)").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "greaterThan(2.0, 1.0)").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "greaterThan(1, 2)").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "lessThanEqual(2.0, 2.0)").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "greaterThanEqual(2, 2)").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "lessThanEqual(3, 2)").booleanReturn);
    }

    @Test
    void vecForms() throws Exception {
        boolean[] v2 = (boolean[]) evaluate(VectorType.B_VEC2,
                "lessThan(vec2(1.0, 5.0), vec2(2.0, 5.0))").objectReturn;
        assertArrayEquals(new boolean[]{true, false}, v2);

        boolean[] v3 = (boolean[]) evaluate(VectorType.B_VEC3,
                "greaterThanEqual(vec3(3.0, 2.0, 1.0), vec3(3.0, 3.0, 0.0))").objectReturn;
        assertArrayEquals(new boolean[]{true, false, true}, v3);

        boolean[] v4 = (boolean[]) evaluate(VectorType.B_VEC4,
                "greaterThan(vec4(4.0, 3.0, 2.0, 1.0), vec4(1.0, 3.0, 3.0, 0.0))").objectReturn;
        assertArrayEquals(new boolean[]{true, false, false, true}, v4);
    }

    @Test
    void ivecFormsAndFreshness() throws Exception {
        boolean[] i3 = (boolean[]) evaluate(VectorType.B_VEC3,
                "lessThanEqual(ivec3(1, 2, 3), ivec3(1, 1, 4))").objectReturn;
        assertArrayEquals(new boolean[]{true, false, true}, i3);

        Object first = evaluate(VectorType.B_VEC2,
                "lessThan(vec2(1.0, 2.0), vec2(2.0, 2.0))").objectReturn;
        Object second = evaluate(VectorType.B_VEC2,
                "lessThan(vec2(9.0, 2.0), vec2(2.0, 2.0))").objectReturn;
        assertNotSame(first, second);
        assertArrayEquals(new boolean[]{true, false}, (boolean[]) first);
        assertArrayEquals(new boolean[]{false, false}, (boolean[]) second);
        assertEquals(2, ((boolean[]) first).length);
    }
}
