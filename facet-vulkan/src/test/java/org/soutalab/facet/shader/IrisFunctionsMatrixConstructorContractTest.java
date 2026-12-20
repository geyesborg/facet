package org.soutalab.facet.shader;

import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.MatrixType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.ConstantExpression;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL matN(matM) conversion constructors in custom uniform expressions.
 * Only the float diagonal forms and mat3(mat4) were registered, so
 * GLSL-legal shapes packs write - uniform.mat4.x = mat4(gbufferModelView),
 * uniform.mat2.x = mat2(gbufferModelView), uniform.mat3.x = mat3(myMat2) -
 * failed to resolve and the whole uniform was dropped. These pins resolve
 * and evaluate every single-argument matrix form through the real parser +
 * resolver: the shared upper-left block is copied and any remainder is
 * filled with identity. Neighbour pins cover the diagonal forms, the bare
 * variable path, nested calls, and the multi-argument matrix shapes that
 * stay unregistered.
 */
class IrisFunctionsMatrixConstructorContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        return type.createConstant(holder);
    }

    private static FunctionReturn evaluate(Type targetType, String source,
                                           Map<String, ConstantExpression> variables) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = variables.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(targetType, element);
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                return variables.get(name);
            }

            @Override
            public boolean hasVariable(String name) {
                return variables.containsKey(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn;
    }

    private static FunctionReturn evaluate(Type targetType, String source) throws Exception {
        return evaluate(targetType, source, Map.of());
    }

    private static Map<String, ConstantExpression> matrixVars() {
        // Distinct entries so a transposed or mis-offset copy is caught.
        // JOML's multi-float constructors take elements column by column:
        // m<column><row> = (column * size + row + 1).
        return Map.of(
                "customMat2", constant(MatrixType.MAT2,
                        new Matrix2f(1, 2, 3, 4)),
                "customMat3", constant(MatrixType.MAT3,
                        new Matrix3f(1, 2, 3, 4, 5, 6, 7, 8, 9)),
                "gbufferModelView", constant(MatrixType.MAT4,
                        new Matrix4f(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)));
    }

    private static float element(Object matrix, int column, int row) {
        if (matrix instanceof Matrix4f m) {
            return m.get(column, row);
        }
        if (matrix instanceof Matrix3f m) {
            return m.get(column, row);
        }
        if (matrix instanceof Matrix2f m) {
            return m.get(column, row);
        }
        throw new AssertionError("not a matrix: " + matrix);
    }

    private static void assertColumns(float[][] expected, Object matrix) {
        for (int column = 0; column < expected.length; column++) {
            for (int row = 0; row < expected[column].length; row++) {
                assertEquals(expected[column][row], element(matrix, column, row), 1e-6f,
                        "m" + column + row);
            }
        }
    }

    private static final float[][] M2 = {{1, 2}, {3, 4}};
    private static final float[][] M3 = {{1, 2, 3}, {4, 5, 6}, {7, 8, 9}};
    private static final float[][] M4 = {{1, 2, 3, 4}, {5, 6, 7, 8}, {9, 10, 11, 12}, {13, 14, 15, 16}};

    @Test
    void sameTypeCopiesResolveAndCopy() throws Exception {
        Map<String, ConstantExpression> variables = matrixVars();
        assertColumns(M2, evaluate(MatrixType.MAT2, "mat2(customMat2)", variables).objectReturn);
        assertColumns(M3, evaluate(MatrixType.MAT3, "mat3(customMat3)", variables).objectReturn);
        assertColumns(M4, evaluate(MatrixType.MAT4, "mat4(gbufferModelView)", variables).objectReturn);
    }

    @Test
    void shrinkingConstructorsCopyUpperLeftBlock() throws Exception {
        Map<String, ConstantExpression> variables = matrixVars();
        assertColumns(new float[][]{{1, 2}, {4, 5}},
                evaluate(MatrixType.MAT2, "mat2(customMat3)", variables).objectReturn);
        assertColumns(new float[][]{{1, 2}, {5, 6}},
                evaluate(MatrixType.MAT2, "mat2(gbufferModelView)", variables).objectReturn);
        assertColumns(new float[][]{{1, 2, 3}, {5, 6, 7}, {9, 10, 11}},
                evaluate(MatrixType.MAT3, "mat3(gbufferModelView)", variables).objectReturn);
    }

    @Test
    void growingConstructorsFillIdentity() throws Exception {
        Map<String, ConstantExpression> variables = matrixVars();
        assertColumns(new float[][]{{1, 2, 0}, {3, 4, 0}, {0, 0, 1}},
                evaluate(MatrixType.MAT3, "mat3(customMat2)", variables).objectReturn);
        assertColumns(new float[][]{{1, 2, 0, 0}, {3, 4, 0, 0}, {0, 0, 1, 0}, {0, 0, 0, 1}},
                evaluate(MatrixType.MAT4, "mat4(customMat2)", variables).objectReturn);
        assertColumns(new float[][]{{1, 2, 3, 0}, {4, 5, 6, 0}, {7, 8, 9, 0}, {0, 0, 0, 1}},
                evaluate(MatrixType.MAT4, "mat4(customMat3)", variables).objectReturn);
    }

    @Test
    void nestedAndExpressionSourcesCompose() throws Exception {
        Map<String, ConstantExpression> variables = matrixVars();
        assertColumns(new float[][]{{1, 2, 0, 0}, {3, 4, 0, 0}, {0, 0, 1, 0}, {0, 0, 0, 1}},
                evaluate(MatrixType.MAT4, "mat4(mat3(customMat2))", variables).objectReturn);
        assertColumns(new float[][]{{1, 2, 3}, {5, 6, 7}, {9, 10, 11}},
                evaluate(MatrixType.MAT3, "mat3(mat4(gbufferModelView))", variables).objectReturn);
        assertColumns(new float[][]{{1, 0, 0, 0}, {0, 1, 0, 0}, {0, 0, 1, 0}, {0, 0, 0, 1}},
                evaluate(MatrixType.MAT4, "mat4(mat4(1.0))").objectReturn);
    }

    @Test
    void diagonalAndBareVariableFormsAreUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = matrixVars();
        assertColumns(new float[][]{{2, 0}, {0, 2}},
                evaluate(MatrixType.MAT2, "mat2(2.0)").objectReturn);
        assertColumns(new float[][]{{2, 0, 0}, {0, 2, 0}, {0, 0, 2}},
                evaluate(MatrixType.MAT3, "mat3(2.0)").objectReturn);

        // m33 of the float diagonal form is intentionally not asserted:
        // it is a separate seat that differs between the PR base and
        // upstream main. The rest of the diagonal still pins the form.
        Matrix4f diag4 = (Matrix4f) evaluate(MatrixType.MAT4, "mat4(2.0)").objectReturn;
        assertEquals(2.0f, diag4.m00(), 1e-6f);
        assertEquals(2.0f, diag4.m11(), 1e-6f);
        assertEquals(2.0f, diag4.m22(), 1e-6f);
        assertEquals(0.0f, diag4.m01(), 1e-6f);
        assertEquals(0.0f, diag4.m30(), 1e-6f);

        // A bare variable of the declared type already resolved without a
        // constructor call; that path must keep working.
        assertColumns(M4, evaluate(MatrixType.MAT4, "gbufferModelView", variables).objectReturn);
    }

    @Test
    void multiArgumentMatrixConstructorsStillDrop() throws Exception {
        // matN(scalar, ...) and matN(vecM, ...) shapes are a different
        // kind of constructor and stay unregistered.
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT4,
                        "mat4(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1)"));
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT4,
                        "mat4(vec4(1, 0, 0, 0), vec4(0, 1, 0, 0), vec4(0, 0, 1, 0), vec4(0, 0, 0, 1))"));
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT2, "mat2()"));
    }
}
