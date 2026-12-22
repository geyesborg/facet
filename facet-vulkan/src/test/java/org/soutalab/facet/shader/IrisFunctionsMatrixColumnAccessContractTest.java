package org.soutalab.facet.shader;

import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector2f;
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
 * Matrix column access was registered only for mat4, so a custom uniform
 * reading a column of a declared mat2/mat3 variable (viewRot.x,
 * mat3(1.0).y) failed to resolve and dropped, while the mat4 form and the
 * mat2/mat3 constructors and arithmetic all resolve. Column accessors now
 * exist for mat2 -> vec2 and mat3 -> vec3 beside mat4 -> vec4, in bounds
 * only.
 */
class IrisFunctionsMatrixColumnAccessContractTest {

    private static final FunctionContext VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            Object value = switch (name) {
                case "m2" -> new Matrix2f().m00(1.0f).m01(2.0f).m10(3.0f).m11(4.0f);
                case "m3" -> new Matrix3f().m00(1.0f).m01(2.0f).m02(3.0f)
                        .m10(4.0f).m11(5.0f).m12(6.0f).m20(7.0f).m21(8.0f).m22(9.0f);
                case "m4" -> new Matrix4f().scale(2.0f, 3.0f, 4.0f);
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
            case "m2" -> MatrixType.MAT2;
            case "m3" -> MatrixType.MAT3;
            case "m4" -> MatrixType.MAT4;
            default -> null;
        };
    }

    private static Object evaluate(Type targetType, String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions, IrisFunctionsMatrixColumnAccessContractTest::variableType, true);
        Expression expression = resolver.resolveExpression(
                targetType, Parser.parse(source, IrisOptions.options));
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(VARIABLES, functionReturn);
        return functionReturn.objectReturn;
    }

    @Test
    void mat2ColumnsResolve() throws Exception {
        assertEquals(new Vector2f(1.0f, 2.0f), evaluate(VectorType.VEC2, "m2.x"));
        assertEquals(new Vector2f(3.0f, 4.0f), evaluate(VectorType.VEC2, "m2.y"));
        assertEquals(new Vector2f(3.0f, 4.0f), evaluate(VectorType.VEC2, "m2.1"));
        assertEquals(new Vector2f(1.0f, 2.0f),
                evaluate(VectorType.VEC2, "mat2(1.0, 2.0, 3.0, 4.0).x"));
    }

    @Test
    void mat3ColumnsResolve() throws Exception {
        assertEquals(new Vector3f(1.0f, 2.0f, 3.0f), evaluate(VectorType.VEC3, "m3.x"));
        assertEquals(new Vector3f(4.0f, 5.0f, 6.0f), evaluate(VectorType.VEC3, "m3.g"));
        assertEquals(new Vector3f(7.0f, 8.0f, 9.0f), evaluate(VectorType.VEC3, "m3.2"));
        assertEquals(new Vector3f(0.0f, 1.0f, 0.0f),
                evaluate(VectorType.VEC3, "mat3(1.0).y"));
    }

    @Test
    void mat4ColumnNeighbourStillResolves() throws Exception {
        assertEquals(new Vector4f(2.0f, 0.0f, 0.0f, 0.0f),
                evaluate(VectorType.VEC4, "m4.x"));
    }

    @Test
    void outOfBoundsColumnsStayRefused() {
        assertThrows(RuntimeException.class, () -> evaluate(VectorType.VEC2, "m2.z"));
        assertThrows(RuntimeException.class, () -> evaluate(VectorType.VEC3, "m3.w"));
        assertThrows(RuntimeException.class, () -> evaluate(VectorType.VEC3, "m3.3"));
    }
}
