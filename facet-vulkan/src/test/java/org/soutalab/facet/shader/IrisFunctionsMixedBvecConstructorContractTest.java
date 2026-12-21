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
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * GLSL splat, mixed and truncating bvec constructors were
 * unregistered in IrisFunctions (only the exact-arity boolean
 * forms from the generic VectorConstructor existed), so a custom
 * uniform written bvec3(flags, true), bvec4(bvec2, bvec2),
 * bvec2(flags3) or bvec2(true) failed to resolve and dropped,
 * even though the vec equivalents resolve and any/all/not over
 * the same declared bvec resolve. These pins resolve and
 * evaluate the constructor shapes over declared bvec2/3/4
 * variables through the real parser + resolver.
 */
class IrisFunctionsMixedBvecConstructorContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "b2", new boolean[]{true, false},
            "b3", new boolean[]{true, false, true},
            "b4", new boolean[]{false, true, false, true});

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
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void splatAndMixedForms() throws Exception {
        assertArrayEquals(new boolean[]{true, true},
                (boolean[]) evaluate("bvec2(true)", VectorType.B_VEC2).objectReturn);
        assertArrayEquals(new boolean[]{false, false, false},
                (boolean[]) evaluate("bvec3(false)", VectorType.B_VEC3).objectReturn);
        assertArrayEquals(new boolean[]{true, false, true},
                (boolean[]) evaluate("bvec3(b2, true)", VectorType.B_VEC3).objectReturn);
        assertArrayEquals(new boolean[]{true, true, false},
                (boolean[]) evaluate("bvec3(true, b2)", VectorType.B_VEC3).objectReturn);
        assertArrayEquals(new boolean[]{true, false, true, false},
                (boolean[]) evaluate("bvec4(b2, b2)", VectorType.B_VEC4).objectReturn);
        assertArrayEquals(new boolean[]{true, false, true, false},
                (boolean[]) evaluate("bvec4(b3, false)", VectorType.B_VEC4).objectReturn);
    }

    @Test
    void truncatingAndIdentityForms() throws Exception {
        assertArrayEquals(new boolean[]{true, false},
                (boolean[]) evaluate("bvec2(b3)", VectorType.B_VEC2).objectReturn);
        assertArrayEquals(new boolean[]{false, true, false},
                (boolean[]) evaluate("bvec3(b4)", VectorType.B_VEC3).objectReturn);
        assertArrayEquals(new boolean[]{true, false, true},
                (boolean[]) evaluate("bvec3(b2, b2)", VectorType.B_VEC3).objectReturn);
        Object identity = evaluate("bvec3(b3)", VectorType.B_VEC3).objectReturn;
        assertArrayEquals(new boolean[]{true, false, true}, (boolean[]) identity);
        assertNotSame(VARIABLES.get("b3"), identity);
    }

    @Test
    void neighboursStillResolve() throws Exception {
        assertArrayEquals(new boolean[]{true, false},
                (boolean[]) evaluate("bvec2(true, false)", VectorType.B_VEC2).objectReturn);
        assertEquals(true, evaluate("any(b3)", Type.Boolean).booleanReturn);
        assertEquals(false, evaluate("all(b3)", Type.Boolean).booleanReturn);
        Vector3f vec = (Vector3f) evaluate("vec3(1.0)", VectorType.VEC3).objectReturn;
        assertEquals(1.0f, vec.x);
        assertEquals(1.0f, vec.z);
        Vector3i ivec = (Vector3i) evaluate("ivec3(1, 2, 3)", VectorType.I_VEC3).objectReturn;
        assertEquals(2, ivec.y);
    }
}
