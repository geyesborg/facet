package org.soutalab.facet.shader.stareval.expression;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.function.TypedFunction;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A built {@link CallExpression} keeps the arguments it was built with:
 * the resolver hands over the array it filled while trying candidate
 * overloads, so the call freezes a copy instead of retaining that array
 * for a later producer write to rewrite the installed call.
 */
class CallExpressionFrozenArgumentsContractTest {

    private static final class Leaf implements VariableExpression {
        private final String name;

        Leaf(String name) {
            this.name = name;
        }

        @Override
        public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Records the argument identities each evaluation actually receives. */
    private static final class RecordingFunction implements TypedFunction {
        private final List<Expression> seen = new ArrayList<>();

        @Override
        public Type getReturnType() {
            return Type.Float;
        }

        @Override
        public Parameter[] getParameters() {
            return new Parameter[0];
        }

        @Override
        public void evaluateTo(Expression[] params, FunctionContext context,
                               FunctionReturn functionReturn) {
            seen.clear();
            seen.addAll(List.of(params));
        }

        @Override
        public boolean isPure() {
            // Not pure, so partialEval never folds the call away.
            return false;
        }
    }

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

    @Test
    void producerMutationDoesNotMoveBuiltCall() {
        Leaf first = new Leaf("first");
        Leaf second = new Leaf("second");
        Expression[] produced = {first, second};
        RecordingFunction function = new RecordingFunction();
        CallExpression call = new CallExpression(function, produced);

        produced[0] = new Leaf("swapped");
        produced[1] = null;

        call.evaluateTo(NO_VARIABLES, new FunctionReturn());
        assertEquals(List.of(first, second), function.seen);
        assertSame(first, function.seen.get(0));
        assertSame(second, function.seen.get(1));

        List<VariableExpression> variables = new ArrayList<>();
        call.listVariables(variables);
        assertEquals(List.of(first, second), variables);
    }

    @Test
    void orderEmptyAndPartialEvalIdentityArePreserved() {
        Leaf a = new Leaf("a");
        Leaf b = new Leaf("b");
        RecordingFunction function = new RecordingFunction();
        CallExpression call = new CallExpression(function, new Expression[]{b, a});

        call.evaluateTo(NO_VARIABLES, new FunctionReturn());
        assertEquals(List.of(b, a), function.seen);
        // Nothing simplifies (leaves return themselves, function is not
        // pure), so partialEval hands back the same installed call.
        assertSame(call, call.partialEval(NO_VARIABLES, new FunctionReturn()));

        CallExpression empty = new CallExpression(function, new Expression[0]);
        empty.evaluateTo(NO_VARIABLES, new FunctionReturn());
        assertEquals(List.of(), function.seen);
        List<VariableExpression> variables = new ArrayList<>();
        empty.listVariables(variables);
        assertEquals(List.of(), variables);
    }

    @Test
    void nullFunctionArgumentsAndElementsAreRefused() {
        RecordingFunction function = new RecordingFunction();
        Leaf leaf = new Leaf("a");
        assertThrows(NullPointerException.class,
                () -> new CallExpression(null, new Expression[]{leaf}));
        assertThrows(NullPointerException.class,
                () -> new CallExpression(function, null));
        assertThrows(NullPointerException.class,
                () -> new CallExpression(function, new Expression[]{leaf, null}));
    }
}
