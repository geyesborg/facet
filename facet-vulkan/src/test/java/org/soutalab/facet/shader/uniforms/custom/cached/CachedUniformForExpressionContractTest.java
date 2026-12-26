package org.soutalab.facet.shader.uniforms.custom.cached;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code CachedUniform.forExpression} dispatches on the declared type and
 * captures the expression and context in the supplier it hands the seat, so
 * a null in any of the three used to fail as a bare NullPointerException -
 * in the dispatch for a null type, on the first update for a null
 * expression or context - naming neither the uniform nor the
 * missing piece, which is all the caller's catch logs. Each null is now
 * refused by name before any seat is built; a complete call is unchanged.
 */
class CachedUniformForExpressionContractTest {

    private static final Expression TRUE_EXPRESSION = new Expression() {
        @Override
        public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
            functionReturn.booleanReturn = true;
        }

        @Override
        public void listVariables(Collection<? super VariableExpression> variables) {
        }
    };

    private static final FunctionContext EMPTY_CONTEXT = new FunctionContext() {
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
    void aNullTypeIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> CachedUniform.forExpression("flag", null, TRUE_EXPRESSION, EMPTY_CONTEXT));
        assertTrue(e.getMessage().contains("type for cached uniform flag"), e.getMessage());
    }

    @Test
    void aNullExpressionIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> CachedUniform.forExpression("flag", Type.Boolean, null, EMPTY_CONTEXT));
        assertTrue(e.getMessage().contains("expression for cached uniform flag"), e.getMessage());
    }

    @Test
    void aNullContextIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> CachedUniform.forExpression("flag", Type.Boolean, TRUE_EXPRESSION, null));
        assertTrue(e.getMessage().contains("context for cached uniform flag"), e.getMessage());
    }

    @Test
    void aCompleteCallStillBuildsTheSeat() {
        CachedUniform uniform = CachedUniform.forExpression("flag", Type.Boolean, TRUE_EXPRESSION, EMPTY_CONTEXT);
        assertEquals("flag", uniform.getName());
        assertEquals(Type.Boolean, uniform.getType());
    }
}
