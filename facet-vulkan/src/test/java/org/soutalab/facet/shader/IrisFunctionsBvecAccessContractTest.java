package org.soutalab.facet.shader;

import org.joml.Vector3f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Collection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * GLSL bvec component access and swizzles were unregistered in
 * IrisFunctions (only vec/ivec accessors existed), so a custom
 * uniform reading flags.x or flags.xy over a declared bvec
 * failed to resolve and dropped, even though any/all/not/mix
 * over the same bvec resolve. These pins resolve and evaluate
 * single-component and swizzle access over declared bvec2/3/4
 * variables through the real parser + resolver.
 */
class IrisFunctionsBvecAccessContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "b2", new boolean[]{true, false},
            "b3", new boolean[]{true, false, true},
            "b4", new boolean[]{false, true, false, true},
            "v3", new Vector3f(1.0f, 2.0f, 3.0f),
            "i3", new Vector3i(4, 5, 6));

    private static final FunctionContext CONTEXT = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            Object value = VARIABLES.get(name);
            if (value == null) {
                return null;
            }
            return new Expression() {
                @Override
                public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                    functionReturn.objectReturn = value;
                }

                @Override
                public void listVariables(Collection<? super VariableExpression> variables) {
                }
            };
        }

        @Override
        public boolean hasVariable(String name) {
            return VARIABLES.containsKey(name);
        }
    };

    private static FunctionReturn evaluate(String source, Type resultType) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> switch (name) {
            case "b2" -> VectorType.B_VEC2;
            case "b3" -> VectorType.B_VEC3;
            case "b4" -> VectorType.B_VEC4;
            case "v3" -> VectorType.VEC3;
            case "i3" -> VectorType.I_VEC3;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void singleComponentAccess() throws Exception {
        assertEquals(true, evaluate("b2.x", Type.Boolean).booleanReturn);
        assertEquals(false, evaluate("b2.y", Type.Boolean).booleanReturn);
        assertEquals(false, evaluate("b3.g", Type.Boolean).booleanReturn);
        assertEquals(true, evaluate("b3.z", Type.Boolean).booleanReturn);
        assertEquals(false, evaluate("b4.r", Type.Boolean).booleanReturn);
        assertEquals(true, evaluate("b4.w", Type.Boolean).booleanReturn);
        assertEquals(true, evaluate("b4.a", Type.Boolean).booleanReturn);
    }

    @Test
    void swizzleAccess() throws Exception {
        assertArrayEquals(new boolean[]{false, true},
                (boolean[]) evaluate("b2.yx", VectorType.B_VEC2).objectReturn);
        assertArrayEquals(new boolean[]{true, false, true},
                (boolean[]) evaluate("b3.zyx", VectorType.B_VEC3).objectReturn);
        assertArrayEquals(new boolean[]{true, true},
                (boolean[]) evaluate("b3.xx", VectorType.B_VEC2).objectReturn);
        assertArrayEquals(new boolean[]{true, false, true, false},
                (boolean[]) evaluate("b4.wzyx", VectorType.B_VEC4).objectReturn);
        assertArrayEquals(new boolean[]{true, false},
                (boolean[]) evaluate("b4.yz", VectorType.B_VEC2).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(2.0f, evaluate("v3.y", Type.Float).floatReturn);
        assertEquals(new Vector3f(3.0f, 2.0f, 1.0f),
                evaluate("v3.zyx", VectorType.VEC3).objectReturn);
        assertEquals(5, evaluate("i3.y", Type.Int).intReturn);
        assertEquals(new Vector3i(6, 5, 4),
                evaluate("i3.zyx", VectorType.I_VEC3).objectReturn);
        assertEquals(true, evaluate("any(b3)", Type.Boolean).booleanReturn);
        assertEquals(false, evaluate("all(b3)", Type.Boolean).booleanReturn);
    }
}
