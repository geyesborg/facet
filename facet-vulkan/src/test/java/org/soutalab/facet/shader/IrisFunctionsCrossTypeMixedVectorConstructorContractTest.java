package org.soutalab.facet.shader;

import org.joml.Vector2i;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.joml.Vector4i;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL vector constructors convert arguments component-wise, but a
 * cross-type vector argument beside scalar arguments
 * (vec4(ivec2(1, 2), 3.0, 4.0), ivec4(vec2(1.5, 2.5), 3, 4),
 * bvec3(ivec2(1, 0), true)) failed to resolve and dropped the custom
 * uniform, while same-type mixed shapes and single-argument cross-type
 * conversions resolve. Shapes with exactly one cross-type vector argument
 * and target-type scalar arguments now resolve, with the scalar cast
 * constructors' conversion semantics.
 */
class IrisFunctionsCrossTypeMixedVectorConstructorContractTest {

    private static final FunctionContext VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            Object value = switch (name) {
                case "cell" -> new Vector2i(1, 2);
                case "flags" -> new boolean[]{true, false};
                default -> null;
            };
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
            return getVariable(name) != null;
        }
    };

    private static Type variableType(String name) {
        return switch (name) {
            case "cell" -> VectorType.I_VEC2;
            case "flags" -> VectorType.B_VEC2;
            default -> null;
        };
    }

    private static Object evaluate(Type targetType, String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions,
                IrisFunctionsCrossTypeMixedVectorConstructorContractTest::variableType, true);
        Expression expression = resolver.resolveExpression(
                targetType, Parser.parse(source, IrisOptions.options));
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(VARIABLES, functionReturn);
        return functionReturn.objectReturn;
    }

    @Test
    void vecFromIvecAndScalarsResolves() throws Exception {
        assertEquals(new Vector4f(1.0f, 2.0f, 3.0f, 4.0f),
                evaluate(VectorType.VEC4, "vec4(cell, 3.0, 4.0)"));
        assertEquals(new Vector3f(0.5f, 1.0f, 2.0f),
                evaluate(VectorType.VEC3, "vec3(0.5, cell)"));
        assertEquals(new Vector3f(1.0f, 0.0f, 2.0f),
                evaluate(VectorType.VEC3, "vec3(flags, 2.0)"));
    }

    @Test
    void ivecFromVecAndScalarsResolvesTruncating() throws Exception {
        assertEquals(new Vector4i(1, 2, 3, 4),
                evaluate(VectorType.I_VEC4, "ivec4(vec2(1.9, 2.1), 3, 4)"));
        assertEquals(new Vector3i(1, 0, 5),
                evaluate(VectorType.I_VEC3, "ivec3(flags, 5)"));
    }

    @Test
    void bvecFromIvecAndScalarResolves() throws Exception {
        assertArrayEquals(new boolean[]{true, true, true},
                (boolean[]) evaluate(VectorType.B_VEC3, "bvec3(cell, true)"));
        assertArrayEquals(new boolean[]{false, true, false},
                (boolean[]) evaluate(VectorType.B_VEC3, "bvec3(false, vec2(0.0, 1.0))"));
    }

    @Test
    void trailingCrossTypeVectorTruncates() throws Exception {
        assertEquals(new Vector3f(9.0f, 1.0f, 2.0f),
                evaluate(VectorType.VEC3, "vec3(9.0, ivec3(1, 2, 3))"));
    }

    @Test
    void sameTypeAndConversionNeighboursStillResolve() throws Exception {
        assertEquals(new Vector4f(1.0f, 2.0f, 3.0f, 4.0f),
                evaluate(VectorType.VEC4, "vec4(vec2(1.0, 2.0), 3.0, 4.0)"));
        assertEquals(new Vector3f(1.0f, 2.0f, 3.0f),
                evaluate(VectorType.VEC3, "vec3(ivec3(1, 2, 3))"));
    }

    @Test
    void underFilledShapesStayRefused() {
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC4, "vec4(cell, 3.0)"));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.I_VEC4, "ivec4(flags, 1)"));
    }
}
