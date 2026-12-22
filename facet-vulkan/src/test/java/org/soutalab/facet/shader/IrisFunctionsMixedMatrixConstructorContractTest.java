package org.soutalab.facet.shader;

import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.MatrixType;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL matrix constructors consume arguments component-wise in
 * column-major order, but only the all-scalar and all-column-vector
 * shapes were registered: mat2(vec2(1.0, 2.0), 3.0, 4.0) and friends
 * failed to resolve and dropped the custom uniform. Every mixed
 * float/vec2/vec3/vec4 shape totalling exactly size*size components now
 * resolves; wrong totals stay refused.
 */
class IrisFunctionsMixedMatrixConstructorContractTest {

    private static final FunctionContext VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            Object value = switch (name) {
                case "col" -> new Vector3f(1.0f, 2.0f, 3.0f);
                case "col4" -> new Vector4f(1.0f, 2.0f, 3.0f, 4.0f);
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
            case "col" -> VectorType.VEC3;
            case "col4" -> VectorType.VEC4;
            default -> null;
        };
    }

    private static Object evaluate(Type targetType, String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions, IrisFunctionsMixedMatrixConstructorContractTest::variableType, true);
        Expression expression = resolver.resolveExpression(
                targetType, Parser.parse(source, IrisOptions.options));
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(VARIABLES, functionReturn);
        return functionReturn.objectReturn;
    }

    @Test
    void mat2MixedShapesResolveColumnMajor() throws Exception {
        Matrix2f expected = new Matrix2f().m00(1.0f).m01(2.0f).m10(3.0f).m11(4.0f);
        assertEquals(expected, evaluate(MatrixType.MAT2, "mat2(vec2(1.0, 2.0), 3.0, 4.0)"));
        assertEquals(expected, evaluate(MatrixType.MAT2, "mat2(1.0, 2.0, vec2(3.0, 4.0))"));
        assertEquals(expected, evaluate(MatrixType.MAT2, "mat2(1.0, vec2(2.0, 3.0), 4.0)"));
    }

    @Test
    void mat3MixedShapesResolveColumnMajor() throws Exception {
        Matrix3f expected = new Matrix3f().m00(1.0f).m01(2.0f).m02(3.0f)
                .m10(1.0f).m11(2.0f).m12(3.0f).m20(0.0f).m21(0.0f).m22(1.0f);
        assertEquals(expected, evaluate(MatrixType.MAT3, "mat3(col, col, 0.0, 0.0, 1.0)"));
        assertEquals(expected,
                evaluate(MatrixType.MAT3, "mat3(vec2(1.0, 2.0), 3.0, col, vec3(0.0, 0.0, 1.0))"));
    }

    @Test
    void mat4MixedShapesResolveColumnMajor() throws Exception {
        Matrix4f result = (Matrix4f) evaluate(MatrixType.MAT4,
                "mat4(col4, vec3(0.0, 1.0, 0.0), 0.0, vec4(0.0, 0.0, 1.0, 0.0), 0.0, 0.0, 0.0, 1.0)");
        assertEquals(1.0f, result.m00());
        assertEquals(4.0f, result.m03());
        assertEquals(1.0f, result.m11());
        assertEquals(1.0f, result.m22());
        assertEquals(1.0f, result.m33());
    }

    @Test
    void allScalarAndAllColumnNeighboursStillResolve() throws Exception {
        Matrix2f expected = new Matrix2f().m00(1.0f).m01(2.0f).m10(3.0f).m11(4.0f);
        assertEquals(expected, evaluate(MatrixType.MAT2, "mat2(1.0, 2.0, 3.0, 4.0)"));
        assertEquals(expected,
                evaluate(MatrixType.MAT2, "mat2(vec2(1.0, 2.0), vec2(3.0, 4.0))"));
    }

    @Test
    void wrongTotalsStayRefused() {
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT2, "mat2(vec2(1.0, 2.0), 3.0)"));
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT2, "mat2(vec2(1.0, 2.0), 3.0, 4.0, 5.0)"));
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT3, "mat3(col, col)"));
    }
}
