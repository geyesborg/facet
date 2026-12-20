package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL vector relational any(bvec) / all(bvec) were entirely
 * unregistered in IrisFunctions, so a bool custom uniform fed
 * by any(flags) / all(flags) over a declared bvec2/3/4 dropped
 * while not(bvec) resolves componentwise. These pins resolve
 * and evaluate the reductions over declared bvec variables
 * through the real parser + resolver.
 */
class IrisFunctionsAnyAllContractTest {

    private static final Map<String, boolean[]> FLAGS = Map.of(
            "flags2", new boolean[]{true, false},
            "flags3", new boolean[]{true, true, false},
            "flags4", new boolean[]{true, true, true, true},
            "none3", new boolean[]{false, false, false});

    private static final FunctionContext VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            boolean[] value = FLAGS.get(name);
            if (value == null) {
                return null;
            }
            return new Expression() {
                @Override
                public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                    functionReturn.objectReturn = value.clone();
                }

                @Override
                public void listVariables(Collection<? super VariableExpression> variables) {
                }
            };
        }

        @Override
        public boolean hasVariable(String name) {
            return FLAGS.containsKey(name);
        }
    };

    private static boolean evaluate(String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> switch (name) {
            case "flags2" -> VectorType.B_VEC2;
            case "flags3", "none3" -> VectorType.B_VEC3;
            case "flags4" -> VectorType.B_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(Type.Boolean, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(VARIABLES, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void anyForms() throws Exception {
        assertTrue(evaluate("any(flags2)"));
        assertTrue(evaluate("any(flags3)"));
        assertTrue(evaluate("any(flags4)"));
        assertFalse(evaluate("any(none3)"));
    }

    @Test
    void allForms() throws Exception {
        assertFalse(evaluate("all(flags2)"));
        assertFalse(evaluate("all(flags3)"));
        assertTrue(evaluate("all(flags4)"));
        assertFalse(evaluate("all(none3)"));
    }

    @Test
    void composedWithNot() throws Exception {
        // not(bvec) already resolved; the reductions must compose
        // with its bvec result.
        assertTrue(evaluate("any(not(flags3))"));
        assertFalse(evaluate("all(not(flags3))"));
        assertTrue(evaluate("all(not(none3))"));
        assertFalse(evaluate("any(not(flags4))"));
    }
}
