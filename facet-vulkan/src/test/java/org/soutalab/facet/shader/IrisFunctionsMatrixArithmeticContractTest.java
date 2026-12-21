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
 * GLSL matrix arithmetic operators in custom uniform expressions. Only
 * the matrix constructors/conversions were registered, so the forms packs
 * write - gbufferModelView * vec4(...), mat * mat, mat * 2.0, -mat -
 * failed to resolve and the whole uniform was dropped. These pins resolve
 * and evaluate each operator through the real parser + resolver over
 * declared mat/vec variables: matN +/- matN component-wise, matN * matN
 * and matN * vecN / vecN * matN linear-algebraic in operand order,
 * matN * float / float * matN / matN / float scaling every component,
 * and unary -matN. Sources are only read, never mutated (they may be
 * shared uniforms), every result is fresh, and mismatched sizes plus
 * float / matN and matN + float still drop.
 */
class IrisFunctionsMatrixArithmeticContractTest {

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

    /** Rows [1 2 3; 4 5 6; 7 8 9] (JOML get/set take column, row). */
    private static Matrix3f a3() {
        Matrix3f m = new Matrix3f();
        float v = 1.0f;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                m.set(col, row, v++);
            }
        }
        return m;
    }

    private static Map<String, ConstantExpression> variables(Matrix3f a) {
        Matrix4f m4 = new Matrix4f();
        for (int i = 0; i < 4; i++) {
            m4.set(i, i, 3.0f);
        }
        return Map.of(
                "a", constant(MatrixType.MAT3, a),
                "b", constant(MatrixType.MAT3, new Matrix3f().identity().scale(2.0f)),
                "m2", constant(MatrixType.MAT2, new Matrix2f(1.0f, 3.0f, 2.0f, 4.0f)),
                "m4", constant(MatrixType.MAT4, m4),
                "v3", constant(VectorType.VEC3, new Vector3f(1.0f, 0.0f, 0.0f)),
                "v4", constant(VectorType.VEC4, new Vector4f(1.0f, 2.0f, 3.0f, 4.0f)));
    }

    @Test
    void matrixTimesVectorAndVectorTimesMatrixKeepOperandOrder() throws Exception {
        Map<String, ConstantExpression> variables = variables(a3());
        // a * e0 is the first column; e0 * a is the first row.
        Vector3f column = (Vector3f) evaluate(VectorType.VEC3, "a * v3", variables).objectReturn;
        assertEquals(1.0f, column.x, 1e-6f);
        assertEquals(4.0f, column.y, 1e-6f);
        assertEquals(7.0f, column.z, 1e-6f);

        Vector3f row = (Vector3f) evaluate(VectorType.VEC3, "v3 * a", variables).objectReturn;
        assertEquals(1.0f, row.x, 1e-6f);
        assertEquals(2.0f, row.y, 1e-6f);
        assertEquals(3.0f, row.z, 1e-6f);

        Vector2f v2 = (Vector2f) evaluate(VectorType.VEC2, "m2 * vec2(1.0, 0.0)", variables).objectReturn;
        assertEquals(1.0f, v2.x, 1e-6f);
        assertEquals(3.0f, v2.y, 1e-6f);

        Vector4f v4 = (Vector4f) evaluate(VectorType.VEC4, "m4 * v4", variables).objectReturn;
        assertEquals(3.0f, v4.x, 1e-6f);
        assertEquals(12.0f, v4.w, 1e-6f);
        Vector4f v4r = (Vector4f) evaluate(VectorType.VEC4, "v4 * m4", variables).objectReturn;
        assertEquals(6.0f, v4r.y, 1e-6f);
    }

    @Test
    void matrixTimesMatrixIsLinearAlgebraic() throws Exception {
        Matrix3f a = a3();
        Map<String, ConstantExpression> variables = variables(a);
        Matrix3f squared = (Matrix3f) evaluate(MatrixType.MAT3, "a * a", variables).objectReturn;
        // (col 0, row 0) = 1*1 + 2*4 + 3*7; (col 2, row 2) = 7*3 + 8*6 + 9*9.
        assertEquals(30.0f, squared.get(0, 0), 1e-6f);
        assertEquals(150.0f, squared.get(2, 2), 1e-6f);

        Matrix4f m4 = (Matrix4f) evaluate(MatrixType.MAT4, "m4 * m4", variables).objectReturn;
        assertEquals(9.0f, m4.get(0, 0), 1e-6f);
        assertEquals(0.0f, m4.get(1, 0), 1e-6f);

        // The shared source matrix is only read, never mutated.
        assertEquals(1.0f, a.get(0, 0), 1e-6f);
        assertEquals(9.0f, a.get(2, 2), 1e-6f);
    }

    @Test
    void matrixAddSubtractAndNegateAreComponentWise() throws Exception {
        Map<String, ConstantExpression> variables = variables(a3());
        Matrix3f sum = (Matrix3f) evaluate(MatrixType.MAT3, "a + b", variables).objectReturn;
        assertEquals(3.0f, sum.get(0, 0), 1e-6f);
        assertEquals(2.0f, sum.get(1, 0), 1e-6f);
        assertEquals(11.0f, sum.get(2, 2), 1e-6f);

        Matrix3f difference = (Matrix3f) evaluate(MatrixType.MAT3, "a - b", variables).objectReturn;
        assertEquals(-1.0f, difference.get(0, 0), 1e-6f);
        assertEquals(7.0f, difference.get(2, 2), 1e-6f);

        Matrix3f negated = (Matrix3f) evaluate(MatrixType.MAT3, "-a", variables).objectReturn;
        assertEquals(-1.0f, negated.get(0, 0), 1e-6f);
        assertEquals(-9.0f, negated.get(2, 2), 1e-6f);
    }

    @Test
    void matrixScalarFormsScaleEveryComponent() throws Exception {
        Map<String, ConstantExpression> variables = variables(a3());
        Matrix3f doubled = (Matrix3f) evaluate(MatrixType.MAT3, "a * 2.0", variables).objectReturn;
        assertEquals(2.0f, doubled.get(0, 0), 1e-6f);
        assertEquals(18.0f, doubled.get(2, 2), 1e-6f);

        Matrix3f doubledLeft = (Matrix3f) evaluate(MatrixType.MAT3, "2.0 * a", variables).objectReturn;
        assertEquals(10.0f, doubledLeft.get(1, 1), 1e-6f);

        Matrix3f halved = (Matrix3f) evaluate(MatrixType.MAT3, "a / 2.0", variables).objectReturn;
        assertEquals(0.5f, halved.get(0, 0), 1e-6f);
        assertEquals(4.5f, halved.get(2, 2), 1e-6f);

        // Off-diagonal components scale too (JOML scale() alone would not
        // be the GLSL component-wise form for every entry).
        Matrix4f scaled4 = (Matrix4f) evaluate(MatrixType.MAT4, "m4 * 2.0", variables).objectReturn;
        assertEquals(6.0f, scaled4.get(3, 3), 1e-6f);
    }

    @Test
    void mismatchedAndNonGlslFormsStillDrop() {
        Map<String, ConstantExpression> variables = variables(a3());
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC4, "a * v4", variables));
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT3, "a + m4", variables));
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT3, "2.0 / a", variables));
        assertThrows(RuntimeException.class,
                () -> evaluate(MatrixType.MAT3, "a + 1.0", variables));
    }
}
