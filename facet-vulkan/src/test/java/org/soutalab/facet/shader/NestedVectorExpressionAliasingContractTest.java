package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.BooleanVectorizedFunction;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.parsing.VectorizedFunction;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.AbstractTypedFunction;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.function.TypedFunction;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #2585: nested same-operation vector expressions aliased shared
 * function state. The JOML helpers captured one result vector per
 * registered function, so {@code (a + b) + (c + d)} computed
 * {@code 2 * (c + d)}; {@link VectorizedFunction} and
 * {@link BooleanVectorizedFunction} kept their operand accessors and index
 * on the registered function, so a nested evaluation overwrote the outer
 * evaluation's operands. These pins evaluate the nested shapes through the
 * production parser/resolver/evaluator (and the vectorized classes
 * directly, since array-form operands have no constructor spelling), plus
 * the single-op forms that must stay unchanged.
 */
class NestedVectorExpressionAliasingContractTest {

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
    void nestedSameOpBinaryVectorExpressions() throws Exception {
        // (1,1,0) + (1,1,2) = (2,2,2); the shared result made it 2*(1,1,2).
        Vector3f sum = (Vector3f) evaluate(VectorType.VEC3,
                "(vec3(1.0, 0.0, 0.0) + vec3(0.0, 1.0, 0.0))"
                        + " + (vec3(0.0, 0.0, 1.0) + vec3(1.0, 1.0, 1.0))").objectReturn;
        assertEquals(2.0f, sum.x, 1e-6f);
        assertEquals(2.0f, sum.y, 1e-6f);
        assertEquals(2.0f, sum.z, 1e-6f);

        // min((2,1), (3,0)) = (2,0); the shared result made it (3,0).
        Vector2f min = (Vector2f) evaluate(VectorType.VEC2,
                "min(min(vec2(5.0, 1.0), vec2(2.0, 9.0)),"
                        + " min(vec2(3.0, 3.0), vec2(4.0, 0.0)))").objectReturn;
        assertEquals(2.0f, min.x, 1e-6f);
        assertEquals(0.0f, min.y, 1e-6f);
    }

    @Test
    void nestedUnaryAndTernaryVectorExpressions() throws Exception {
        // abs(-1,2) + abs(3,-4) = (4,6); the shared result made it (6,8).
        Vector2f absSum = (Vector2f) evaluate(VectorType.VEC2,
                "abs(vec2(-1.0, 2.0)) + abs(vec2(3.0, -4.0))").objectReturn;
        assertEquals(4.0f, absSum.x, 1e-6f);
        assertEquals(6.0f, absSum.y, 1e-6f);

        // clamp((0,2), (1,1), (2,2)) = (1,2); the shared result made
        // every operand read as the last clamp result, (2,2).
        Vector2f clamped = (Vector2f) evaluate(VectorType.VEC2,
                "clamp(clamp(vec2(-1.0, 5.0), vec2(0.0, 0.0), vec2(2.0, 2.0)),"
                        + " clamp(vec2(1.0, 1.0), vec2(0.0, 0.0), vec2(2.0, 2.0)),"
                        + " clamp(vec2(2.0, 2.0), vec2(0.0, 0.0), vec2(2.0, 2.0)))").objectReturn;
        assertEquals(1.0f, clamped.x, 1e-6f);
        assertEquals(2.0f, clamped.y, 1e-6f);
    }

    @Test
    void singleOpVectorExpressionsUnchanged() throws Exception {
        Vector3f sum = (Vector3f) evaluate(VectorType.VEC3,
                "vec3(1.0, 2.0, 3.0) + vec3(4.0, 5.0, 6.0)").objectReturn;
        assertEquals(5.0f, sum.x, 1e-6f);
        assertEquals(7.0f, sum.y, 1e-6f);
        assertEquals(9.0f, sum.z, 1e-6f);

        Vector2f clamped = (Vector2f) evaluate(VectorType.VEC2,
                "clamp(vec2(-1.0, 5.0), vec2(0.0, 0.0), vec2(2.0, 2.0))").objectReturn;
        assertEquals(0.0f, clamped.x, 1e-6f);
        assertEquals(2.0f, clamped.y, 1e-6f);
    }

    private static Expression intArray(int... values) {
        return new Expression() {
            @Override
            public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                functionReturn.objectReturn = values;
            }

            @Override
            public void listVariables(Collection<? super VariableExpression> variables) {
            }
        };
    }

    private static TypedFunction intBinary(Type returnType, java.util.function.IntBinaryOperator op) {
        return new AbstractTypedFunction(returnType, new Type[]{Type.Int, Type.Int}) {
            @Override
            public void evaluateTo(Expression[] params, FunctionContext context, FunctionReturn functionReturn) {
                params[0].evaluateTo(context, functionReturn);
                int a = functionReturn.intReturn;
                params[1].evaluateTo(context, functionReturn);
                int b = functionReturn.intReturn;
                if (returnType == Type.Boolean) {
                    functionReturn.booleanReturn = op.applyAsInt(a, b) != 0;
                } else {
                    functionReturn.intReturn = op.applyAsInt(a, b);
                }
            }
        };
    }

    @Test
    void nestedVectorizedFunctionEvaluation() {
        VectorizedFunction add = new VectorizedFunction(intBinary(Type.Int, Integer::sum), 2);
        // (1+3, 2+4) + (10+30, 20+40) = (44, 66) through the same
        // registered function nested inside itself.
        Expression nested = new Expression() {
            @Override
            public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                add.evaluateTo(new Expression[]{
                        new Expression() {
                            @Override
                            public void evaluateTo(FunctionContext ctx, FunctionReturn ret) {
                                add.evaluateTo(new Expression[]{intArray(1, 2), intArray(3, 4)}, ctx, ret);
                            }

                            @Override
                            public void listVariables(Collection<? super VariableExpression> variables) {
                            }
                        },
                        new Expression() {
                            @Override
                            public void evaluateTo(FunctionContext ctx, FunctionReturn ret) {
                                add.evaluateTo(new Expression[]{intArray(10, 20), intArray(30, 40)}, ctx, ret);
                            }

                            @Override
                            public void listVariables(Collection<? super VariableExpression> variables) {
                            }
                        }
                }, context, functionReturn);
            }

            @Override
            public void listVariables(Collection<? super VariableExpression> variables) {
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        nested.evaluateTo(NO_VARIABLES, functionReturn);
        assertArrayEquals(new int[]{44, 66}, (int[]) functionReturn.objectReturn);
    }

    @Test
    void reentrantBooleanVectorizedFunctionEvaluation() {
        BooleanVectorizedFunction equals = new BooleanVectorizedFunction(
                intBinary(Type.Boolean, (a, b) -> a == b ? 1 : 0), 2);
        // The second operand re-enters the same function before returning
        // its array; the outer comparison must still see (9,9) == (9,9).
        Expression reentrant = new Expression() {
            @Override
            public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                equals.evaluateTo(new Expression[]{intArray(1, 1), intArray(2, 2)}, context, functionReturn);
                functionReturn.objectReturn = new int[]{9, 9};
            }

            @Override
            public void listVariables(Collection<? super VariableExpression> variables) {
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        equals.evaluateTo(new Expression[]{intArray(9, 9), reentrant}, NO_VARIABLES, functionReturn);
        assertTrue(functionReturn.booleanReturn);
    }
}
