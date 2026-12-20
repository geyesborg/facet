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
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * `uniform.bool.x = true` used to drop: `true`/`false` tokenize as
 * identifiers, the variable map has no such variable, and the resolver
 * threw "Unknown variable". `ExpressionResolver` now falls back to a
 * boolean literal when (and only when) the variable map has no entry, so
 * pack-declared variables of the same name keep winning. Unknown names
 * still throw, and the literal only serves boolean targets — there is no
 * implicit Boolean->scalar cast.
 */
class StarevalBooleanLiteralContractTest {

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

    private static FunctionReturn evaluate(
            Type targetType, String source,
            Function<String, Type> variableTypeMap, FunctionContext context) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions, variableTypeMap, true);
        Expression expression = resolver.resolveExpression(targetType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn;
    }

    private static FunctionReturn evaluate(Type targetType, String source) throws Exception {
        return evaluate(targetType, source, name -> null, NO_VARIABLES);
    }

    @Test
    void trueAndFalseResolveAsBooleanLiterals() throws Exception {
        assertTrue(evaluate(Type.Boolean, "true").booleanReturn);
        assertFalse(evaluate(Type.Boolean, "false").booleanReturn);
    }

    @Test
    void literalsComposeWithBooleanOperatorsAndIf() throws Exception {
        assertFalse(evaluate(Type.Boolean, "true && false").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "true || false").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "!false").booleanReturn);
        assertTrue(evaluate(Type.Boolean, "true == true").booleanReturn);
        assertEquals(1.0f,
                evaluate(Type.Float, "if(false, 3.0, 1.0)").floatReturn, 1e-6f);
    }

    @Test
    void literalsComposeWithBooleanVectors() throws Exception {
        boolean[] value = (boolean[]) evaluate(
                VectorType.B_VEC2, "bvec2(true, false)").objectReturn;
        assertArrayEquals(new boolean[]{true, false}, value);
    }

    @Test
    void declaredVariableOfTheSameNameStillWins() throws Exception {
        // A pack that declares a variable named `true` keeps resolving it
        // through the variable map; the literal is only a fallback.
        FunctionContext variables = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                if (!name.equals("true")) {
                    return null;
                }
                return new Expression() {
                    @Override
                    public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                        functionReturn.booleanReturn = false;
                    }

                    @Override
                    public void listVariables(Collection<? super VariableExpression> vars) {
                    }
                };
            }

            @Override
            public boolean hasVariable(String name) {
                return name.equals("true");
            }
        };
        assertFalse(evaluate(Type.Boolean, "true",
                name -> name.equals("true") ? Type.Boolean : null, variables).booleanReturn);
    }

    @Test
    void unknownNamesStillFailClosed() {
        assertThrows(Exception.class, () -> evaluate(Type.Boolean, "notAVariable"));
        assertThrows(Exception.class, () -> evaluate(Type.Boolean, "tru"));
        // Literals are case-sensitive, matching GLSL.
        assertThrows(Exception.class, () -> evaluate(Type.Boolean, "True"));
        assertThrows(Exception.class, () -> evaluate(Type.Boolean, "TRUE"));
    }

    @Test
    void literalDoesNotImplicitlyCastToScalars() {
        // No Boolean->Int/Float cast is registered: a literal under a
        // non-boolean target fails closed, same as an unknown name did.
        assertThrows(Exception.class, () -> evaluate(Type.Int, "true"));
        assertThrows(Exception.class, () -> evaluate(Type.Float, "false"));
    }
}
