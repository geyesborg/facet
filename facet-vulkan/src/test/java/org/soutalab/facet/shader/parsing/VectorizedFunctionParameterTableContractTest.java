package org.soutalab.facet.shader.parsing;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.function.TypedFunction;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * The vectorized wrappers own their parameter tables. Both build the
 * table internally but used to hand the live array out of
 * {@code getParameters()}, so a write through that handle rewrote the
 * registered function's signature — the table the resolver matches
 * calls against — after registration. The fixed-arity
 * {@link TypedFunction} interfaces already answer with a fresh array
 * per call; these pins hold the two direct implementations that
 * {@code AbstractTypedFunction} does not cover to the same contract.
 */
class VectorizedFunctionParameterTableContractTest {

    private static TypedFunction inner(Type returnType, Type... parameterTypes) {
        TypedFunction.Parameter[] parameters = new TypedFunction.Parameter[parameterTypes.length];
        for (int i = 0; i < parameterTypes.length; i++) {
            parameters[i] = new TypedFunction.Parameter(parameterTypes[i]);
        }
        return new TypedFunction() {
            @Override
            public Type getReturnType() {
                return returnType;
            }

            @Override
            public Parameter[] getParameters() {
                return parameters.clone();
            }

            @Override
            public void evaluateTo(Expression[] params, FunctionContext context,
                                   FunctionReturn functionReturn) {
            }
        };
    }

    @Test
    void vectorizedAccessorMutationDoesNotMoveTheSignature() {
        VectorizedFunction fn = new VectorizedFunction(
                inner(Type.Float, Type.Float, Type.Int), 3);

        TypedFunction.Parameter[] read = fn.getParameters();
        read[0] = new TypedFunction.Parameter(Type.Boolean);
        read[1] = new TypedFunction.Parameter(Type.Boolean);

        assertArrayEquals(new TypedFunction.Parameter[]{
                        new TypedFunction.Parameter(new VectorType.ArrayVector(Type.Float, 3)),
                        new TypedFunction.Parameter(new VectorType.ArrayVector(Type.Int, 3))},
                fn.getParameters());
        assertNotSame(fn.getParameters(), fn.getParameters());
    }

    @Test
    void booleanVectorizedAccessorMutationDoesNotMoveTheSignature() {
        BooleanVectorizedFunction fn = new BooleanVectorizedFunction(
                inner(Type.Boolean, Type.Float, Type.Int), 3, true);

        TypedFunction.Parameter[] read = fn.getParameters();
        read[0] = new TypedFunction.Parameter(Type.Boolean);
        read[1] = new TypedFunction.Parameter(Type.Boolean);

        assertArrayEquals(new TypedFunction.Parameter[]{
                        new TypedFunction.Parameter(VectorType.VEC3),
                        new TypedFunction.Parameter(new VectorType.ArrayVector(Type.Int, 3))},
                fn.getParameters());
        assertNotSame(fn.getParameters(), fn.getParameters());
    }

    @Test
    void answersAsBefore() {
        VectorizedFunction vectorized = new VectorizedFunction(
                inner(Type.Int, Type.Float), 2);
        assertEquals(new VectorType.ArrayVector(Type.Int, 2), vectorized.getReturnType());
        assertArrayEquals(new TypedFunction.Parameter[]{
                        new TypedFunction.Parameter(new VectorType.ArrayVector(Type.Float, 2))},
                vectorized.getParameters());

        BooleanVectorizedFunction bool = new BooleanVectorizedFunction(
                inner(Type.Boolean, Type.Float), 4);
        assertEquals(Type.Boolean, bool.getReturnType());
        assertArrayEquals(new TypedFunction.Parameter[]{
                        new TypedFunction.Parameter(VectorType.VEC4)},
                bool.getParameters());

        assertEquals(0, new VectorizedFunction(inner(Type.Float), 2)
                .getParameters().length);
        assertEquals(0, new BooleanVectorizedFunction(inner(Type.Boolean), 2)
                .getParameters().length);
    }
}
