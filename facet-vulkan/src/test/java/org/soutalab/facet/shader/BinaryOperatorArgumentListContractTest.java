package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Binary operators hand their two operands to the call resolver as a
 * two-element list. Operand order and nesting must survive that
 * hand-off exactly: subtraction and division are not commutative, and
 * a nested binary operand resolves through the same path again.
 */
class BinaryOperatorArgumentListContractTest {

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

    private static Expression resolve(Type targetType, String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null, true);
        return resolver.resolveExpression(targetType, element);
    }

    private static float evaluateToFloat(String source) throws Exception {
        FunctionReturn functionReturn = new FunctionReturn();
        resolve(Type.Float, source).evaluateTo(NO_VARIABLES, functionReturn);
        return functionReturn.floatReturn;
    }

    private static boolean evaluateToBoolean(String source) throws Exception {
        FunctionReturn functionReturn = new FunctionReturn();
        resolve(Type.Boolean, source).evaluateTo(NO_VARIABLES, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void binaryOperandsKeepOrderAndNesting() throws Exception {
        assertEquals(7.0f, evaluateToFloat("10.0 - 3.0"));
        assertEquals(-7.0f, evaluateToFloat("3.0 - 10.0"));
        assertEquals(2.5f, evaluateToFloat("10.0 / 4.0"));
        assertEquals(0.4f, evaluateToFloat("4.0 / 10.0"));
        // Nested binary operands on both sides.
        assertEquals(9.0f, evaluateToFloat("(1.0 + 2.0) * (6.0 - 3.0)"));
        assertEquals(5.0f, evaluateToFloat("10.0 - 3.0 - 2.0"));
        assertEquals(14.0f, evaluateToFloat("2.0 + 3.0 * 4.0"));
    }

    @Test
    void binaryComparisonsKeepOperandOrder() throws Exception {
        assertTrue(evaluateToBoolean("1.0 + 2.0 == 3.0"));
        assertFalse(evaluateToBoolean("1.0 + 2.0 == 4.0"));
        assertTrue(evaluateToBoolean("2.0 < 3.0"));
        assertFalse(evaluateToBoolean("3.0 < 2.0"));
        assertTrue(evaluateToBoolean("vec2(1.0, 2.0) == vec2(1.0, 2.0)"));
        assertFalse(evaluateToBoolean("vec2(1.0, 2.0) == vec2(2.0, 1.0)"));
    }
}
