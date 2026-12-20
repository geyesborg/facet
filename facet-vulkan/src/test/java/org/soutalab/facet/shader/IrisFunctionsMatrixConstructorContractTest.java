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

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * GLSL matrix constructors from scalars and from column vectors
 * were unregistered in IrisFunctions (only the diagonal
 * matN(float) and matN(matM) conversion forms existed), so a
 * custom uniform written mat2(1.0, 2.0, 3.0, 4.0),
 * mat3(col0, col1, col2) or mat4 with sixteen scalars failed
 * to resolve and dropped. These pins resolve and evaluate the
 * scalar and column forms over declared vec/mat variables
 * through the real parser + resolver, with GLSL column-major
 * order pinned (the first arguments fill the first column).
 */
class IrisFunctionsMatrixConstructorContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "v2", new Vector2f(1.0f, 2.0f),
            "v3", new Vector3f(1.0f, 2.0f, 3.0f),
            "v4", new Vector4f(1.0f, 2.0f, 3.0f, 4.0f),
            "m3", new Matrix3f().m00(5.0f));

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
            case "v2" -> VectorType.VEC2;
            case "v3" -> VectorType.VEC3;
            case "v4" -> VectorType.VEC4;
            case "m3" -> MatrixType.MAT3;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void scalarFormsAreColumnMajor() throws Exception {
        Matrix2f m2 = (Matrix2f) evaluate("mat2(1.0, 2.0, 3.0, 4.0)", MatrixType.MAT2).objectReturn;
        assertEquals(1.0f, m2.m00);
        assertEquals(2.0f, m2.m01);
        assertEquals(3.0f, m2.m10);
        assertEquals(4.0f, m2.m11);

        Matrix3f m3 = (Matrix3f) evaluate(
                "mat3(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0)", MatrixType.MAT3).objectReturn;
        assertEquals(1.0f, m3.m00);
        assertEquals(3.0f, m3.m02);
        assertEquals(5.0f, m3.m11);
        assertEquals(7.0f, m3.m20);
        assertEquals(9.0f, m3.m22);

        Matrix4f m4 = (Matrix4f) evaluate(
                "mat4(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0,"
                        + " 9.0, 10.0, 11.0, 12.0, 13.0, 14.0, 15.0, 16.0)",
                MatrixType.MAT4).objectReturn;
        assertEquals(1.0f, m4.m00());
        assertEquals(4.0f, m4.m03());
        assertEquals(6.0f, m4.m11());
        assertEquals(13.0f, m4.m30());
        assertEquals(16.0f, m4.m33());
    }

    @Test
    void columnVectorForms() throws Exception {
        Matrix2f m2 = (Matrix2f) evaluate("mat2(v2, vec2(3.0, 4.0))", MatrixType.MAT2).objectReturn;
        assertEquals(1.0f, m2.m00);
        assertEquals(2.0f, m2.m01);
        assertEquals(3.0f, m2.m10);
        assertEquals(4.0f, m2.m11);

        Matrix3f m3 = (Matrix3f) evaluate("mat3(v3, v3, vec3(7.0, 8.0, 9.0))", MatrixType.MAT3).objectReturn;
        assertEquals(1.0f, m3.m00);
        assertEquals(3.0f, m3.m02);
        assertEquals(2.0f, m3.m11);
        assertEquals(7.0f, m3.m20);
        assertEquals(9.0f, m3.m22);

        Matrix4f m4 = (Matrix4f) evaluate("mat4(v4, v4, v4, vec4(13.0, 14.0, 15.0, 16.0))",
                MatrixType.MAT4).objectReturn;
        assertEquals(1.0f, m4.m00());
        assertEquals(4.0f, m4.m03());
        assertEquals(2.0f, m4.m11());
        assertEquals(13.0f, m4.m30());
        assertEquals(16.0f, m4.m33());
    }

    @Test
    void neighboursStillResolve() throws Exception {
        Matrix3f diagonal = (Matrix3f) evaluate("mat3(2.0)", MatrixType.MAT3).objectReturn;
        assertEquals(2.0f, diagonal.m00);
        assertEquals(0.0f, diagonal.m10);
        assertEquals(2.0f, diagonal.m22);

        Matrix4f converted = (Matrix4f) evaluate("mat4(m3)", MatrixType.MAT4).objectReturn;
        assertEquals(5.0f, converted.m00());
        assertEquals(1.0f, converted.m33());
    }
}
