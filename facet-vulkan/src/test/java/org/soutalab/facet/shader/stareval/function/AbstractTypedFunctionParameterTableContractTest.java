package org.soutalab.facet.shader.stareval.function;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.expression.Expression;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * A registered {@link AbstractTypedFunction} owns its parameter table.
 * The constructor used to retain the caller's array and
 * {@code getParameters()} handed that same array back out, while
 * {@code equals}/{@code hashCode} are computed over it — so a write
 * through either handle rewrote the installed signature (and its hash)
 * after registration. The fixed-arity {@link TypedFunction} interfaces
 * already answer {@code getParameters()} with a fresh array per call;
 * these pins hold the abstract base to the same contract.
 */
class AbstractTypedFunctionParameterTableContractTest {

    private static AbstractTypedFunction function(TypedFunction.Parameter[] parameters) {
        return new AbstractTypedFunction(Type.Float, parameters, 3, false) {
            @Override
            public void evaluateTo(Expression[] params, FunctionContext context,
                                   FunctionReturn functionReturn) {
            }
        };
    }

    @Test
    void producerMutationDoesNotMoveTheInstalledSignature() {
        TypedFunction.Parameter[] handed = {
                new TypedFunction.Parameter(Type.Float),
                new TypedFunction.Parameter(Type.Int, true)};
        AbstractTypedFunction fn = function(handed);

        handed[0] = new TypedFunction.Parameter(Type.Boolean);
        handed[1] = new TypedFunction.Parameter(Type.Boolean);

        assertArrayEquals(new TypedFunction.Parameter[]{
                        new TypedFunction.Parameter(Type.Float),
                        new TypedFunction.Parameter(Type.Int, true)},
                fn.getParameters());
    }

    @Test
    void accessorMutationDoesNotMoveTheInstalledSignature() {
        AbstractTypedFunction fn = function(new TypedFunction.Parameter[]{
                new TypedFunction.Parameter(Type.Float),
                new TypedFunction.Parameter(Type.Int)});

        TypedFunction.Parameter[] read = fn.getParameters();
        read[0] = new TypedFunction.Parameter(Type.Boolean);
        read[1] = new TypedFunction.Parameter(Type.Boolean);

        assertArrayEquals(new TypedFunction.Parameter[]{
                        new TypedFunction.Parameter(Type.Float),
                        new TypedFunction.Parameter(Type.Int)},
                fn.getParameters());
        assertNotSame(fn.getParameters(), fn.getParameters());
    }

    @Test
    void equalityAndHashSurviveBothHandles() {
        TypedFunction.Parameter[] handed = {new TypedFunction.Parameter(Type.Float)};
        AbstractTypedFunction fn = function(handed);
        AbstractTypedFunction twin = function(
                new TypedFunction.Parameter[]{new TypedFunction.Parameter(Type.Float)});
        int hash = fn.hashCode();

        handed[0] = new TypedFunction.Parameter(Type.Boolean);
        fn.getParameters()[0] = new TypedFunction.Parameter(Type.Boolean);

        assertEquals(twin, fn);
        assertEquals(hash, fn.hashCode());
    }

    @Test
    void typeArrayConstructorAnswersAsBefore() {
        AbstractTypedFunction fn = new AbstractTypedFunction(
                Type.Boolean, new Type[]{Type.Int, Type.Float}) {
            @Override
            public void evaluateTo(Expression[] params, FunctionContext context,
                                   FunctionReturn functionReturn) {
            }
        };

        assertEquals(Type.Boolean, fn.getReturnType());
        assertArrayEquals(new TypedFunction.Parameter[]{
                        new TypedFunction.Parameter(Type.Int),
                        new TypedFunction.Parameter(Type.Float)},
                fn.getParameters());
        assertEquals(0, fn.priority());
        assertEquals(true, fn.isPure());
        assertEquals(0, function(new TypedFunction.Parameter[0]).getParameters().length);
    }
}
