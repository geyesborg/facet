package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contract for custom-uniform operator precedence, as in GLSL/C and
 * Facet's own {@code ProgramEnablement} gate parser: relational
 * operators bind tighter than equality, and {@code &&} binds tighter
 * than {@code ||}. Before the first fix, {@code &&}/{@code ||} shared
 * one priority in {@code IrisOptions} and grouped left-to-right, so
 * {@code true || false && false} evaluated false. Before the second,
 * relational and equality operators shared one priority, so
 * {@code true == 1 < 2} grouped as {@code (true == 1) < 2}.
 */
class StarevalOperatorPrecedenceContractTest {

    @Test
    void andBindsTighterThanOr() throws Exception {
        assertTrue(evalBoolean("true || false && false"));
        assertTrue(evalBoolean("false && true || true"));
        assertTrue(evalBoolean("true && false || true && true"));
        assertTrue(evalBoolean("true || true && false || false"));
        assertFalse(evalBoolean("false || true && false"));
        assertFalse(evalBoolean("false && false || false && true"));
    }

    @Test
    void parenthesisedAndSingleOperatorFormsUnchanged() throws Exception {
        assertFalse(evalBoolean("(true || false) && false"));
        assertTrue(evalBoolean("true || (false && false)"));
        assertTrue(evalBoolean("true && true"));
        assertFalse(evalBoolean("true && false"));
        assertTrue(evalBoolean("false || true"));
        assertFalse(evalBoolean("false || false"));
    }

    @Test
    void relationalBindsTighterThanEquality() throws Exception {
        assertTrue(evalBoolean("true == 1 < 2"));
        assertTrue(evalBoolean("1 < 2 == true"));
        assertFalse(evalBoolean("true == 2 < 1"));
        assertTrue(evalBoolean("false == 2 < 1"));
        assertTrue(evalBoolean("true != 2 < 1"));
        assertFalse(evalBoolean("false != 2 < 1"));
        assertTrue(evalBoolean("true == 2 <= 2"));
        assertTrue(evalBoolean("true == 3 > 2"));
        assertTrue(evalBoolean("true == 3 >= 3"));
        assertFalse(evalBoolean("true == 3 >= 4"));
        // Unicode spellings share the same operators.
        assertTrue(evalBoolean("true == 2 ≤ 2"));
        assertTrue(evalBoolean("true ≠ 2 < 1"));
        // Equality still groups left-to-right among itself, and
        // parenthesised forms keep their explicit grouping.
        assertTrue(evalBoolean("(true == 1 < 2) == true"));
        assertTrue(evalBoolean("true == (1 < 2)"));
    }

    @Test
    void comparisonsStillBindTighterThanLogicalOperators() throws Exception {
        assertTrue(evalBoolean("1 < 2 && true"));
        assertFalse(evalBoolean("1 < 2 && false || false"));
        assertTrue(evalBoolean("false || 1 == 1 && true"));
    }

    @Test
    void shortCircuitStillHoldsAcrossMixedOperators() throws Exception {
        AtomicBoolean evaluated = new AtomicBoolean(false);
        // true || (trap && trap): the || decides before its right operand.
        assertTrue(evalBoolean("true || trap && trap", evaluated));
        assertFalse(evaluated.get(), "|| must not evaluate its right operand when the left is true");

        // (false && trap) || true: the && decides, then the || is satisfied.
        assertTrue(evalBoolean("false && trap || true", evaluated));
        assertFalse(evaluated.get(), "&& must not evaluate its right operand when the left is false");
    }

    /** A variable whose evaluation is observable and would fail the test if reached. */
    private static Expression trapExpression(AtomicBoolean evaluated) {
        return new Expression() {
            @Override
            public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                evaluated.set(true);
                throw new AssertionError("unreachable operand was evaluated");
            }

            @Override
            public void listVariables(java.util.Collection<? super org.soutalab.facet.shader.stareval.expression.VariableExpression> variables) {
            }
        };
    }

    /** A constant boolean, served as a variable: stareval has no boolean
     * literals, so {@code true}/{@code false} reach the resolver as
     * identifiers and must be declared and supplied like variables. */
    private static Expression constantBoolean(boolean value) {
        return new Expression() {
            @Override
            public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                functionReturn.booleanReturn = value;
            }

            @Override
            public void listVariables(java.util.Collection<? super org.soutalab.facet.shader.stareval.expression.VariableExpression> variables) {
            }
        };
    }

    private static boolean evalBoolean(String source) throws Exception {
        return evalBoolean(source, new AtomicBoolean(false));
    }

    private static boolean evalBoolean(String source, AtomicBoolean trapEvaluated) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions,
                name -> ("trap".equals(name) || "true".equals(name) || "false".equals(name)) ? Type.Boolean : null);
        Expression expression = resolver.resolveExpression(Type.Boolean, Parser.parse(source, IrisOptions.options));
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                if ("trap".equals(name)) {
                    return trapExpression(trapEvaluated);
                }
                if ("true".equals(name)) {
                    return constantBoolean(true);
                }
                if ("false".equals(name)) {
                    return constantBoolean(false);
                }
                throw new RuntimeException("Unknown variable: " + name);
            }

            @Override
            public boolean hasVariable(String name) {
                return "trap".equals(name) || "true".equals(name) || "false".equals(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn.booleanReturn;
    }
}
