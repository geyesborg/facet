package org.soutalab.facet.shader;

import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector2f;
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
 * GLSL matrix functions were unregistered in IrisFunctions, so a
 * custom uniform using transpose/determinant/inverse/
 * matrixCompMult/outerProduct failed to resolve and dropped.
 * These pins resolve and evaluate them over declared mat/vec
 * variables through the real parser + resolver. JOML fields are
 * m<column><row>. The shared source matrix must not be mutated.
 */
class IrisFunctionsMatrixContractTest {

    private static Matrix2f m2() {
        Matrix2f m = new Matrix2f();
        m.m00 = 1.0f;
        m.m01 = 2.0f;
        m.m10 = 3.0f;
        m.m11 = 4.0f;
        return m;
    }

    private static final Map<String, Object> VARIABLES = Map.of(
            "m2", m2(),
            "m3", new Matrix3f().scale(2.0f),
            "m4", new Matrix4f().scale(3.0f).m33(3.0f));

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
            case "m2" -> MatrixType.MAT2;
            case "m3" -> MatrixType.MAT3;
            case "m4" -> MatrixType.MAT4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void transposeDeterminantInverse() throws Exception {
        Matrix2f transposed = new Matrix2f();
        transposed.m00 = 1.0f;
        transposed.m01 = 3.0f;
        transposed.m10 = 2.0f;
        transposed.m11 = 4.0f;
        assertEquals(transposed, evaluate("transpose(m2)", MatrixType.MAT2).objectReturn);
        assertEquals(new Matrix3f().scale(2.0f),
                evaluate("transpose(m3)", MatrixType.MAT3).objectReturn);
        assertEquals(-2.0f, evaluate("determinant(m2)", Type.Float).floatReturn);
        assertEquals(8.0f, evaluate("determinant(m3)", Type.Float).floatReturn);
        assertEquals(81.0f, evaluate("determinant(m4)", Type.Float).floatReturn);
        Matrix2f inverse = new Matrix2f();
        inverse.m00 = -2.0f;
        inverse.m01 = 1.0f;
        inverse.m10 = 1.5f;
        inverse.m11 = -0.5f;
        assertEquals(inverse, evaluate("inverse(m2)", MatrixType.MAT2).objectReturn);
        assertEquals(new Matrix4f().scale(1.0f / 3.0f).m33(1.0f / 3.0f),
                evaluate("inverse(m4)", MatrixType.MAT4).objectReturn);
        // The shared source matrix is only read, never mutated.
        assertEquals(m2(), VARIABLES.get("m2"));
    }

    @Test
    void componentWiseAndOuterProduct() throws Exception {
        Matrix2f squared = new Matrix2f();
        squared.m00 = 1.0f;
        squared.m01 = 4.0f;
        squared.m10 = 9.0f;
        squared.m11 = 16.0f;
        assertEquals(squared, evaluate("matrixCompMult(m2, m2)", MatrixType.MAT2).objectReturn);
        assertEquals(new Matrix3f().scale(4.0f),
                evaluate("matrixCompMult(m3, m3)", MatrixType.MAT3).objectReturn);
        // Column j is c scaled by r[j]: columns (3,6) and (4,8).
        Matrix2f outer = new Matrix2f();
        outer.m00 = 3.0f;
        outer.m01 = 6.0f;
        outer.m10 = 4.0f;
        outer.m11 = 8.0f;
        assertEquals(outer,
                evaluate("outerProduct(vec2(1.0, 2.0), vec2(3.0, 4.0))", MatrixType.MAT2).objectReturn);
        Matrix3f outer3 = (Matrix3f) evaluate(
                "outerProduct(vec3(1.0, 0.0, 0.0), vec3(0.0, 5.0, 0.0))", MatrixType.MAT3).objectReturn;
        assertEquals(5.0f, outer3.m10);
        assertEquals(0.0f, outer3.m00);
        assertEquals(m2(), VARIABLES.get("m2"));
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(1.0f, evaluate("step(0.5, 1.0)", Type.Float).floatReturn);
        assertEquals(new Vector2f(1.0f, 2.0f),
                evaluate("abs(vec2(-1.0, 2.0))", VectorType.VEC2).objectReturn);
        assertEquals(m2(), evaluate("mat2(m2)", MatrixType.MAT2).objectReturn);
    }
}
