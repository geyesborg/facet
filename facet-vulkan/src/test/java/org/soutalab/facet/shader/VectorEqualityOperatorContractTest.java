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
import org.soutalab.facet.shader.stareval.function.TypedFunction;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Vector {@code ==}/{@code !=} in custom uniforms (#2578): the operators
 * parse to {@code equals}/{@code notEquals}, but the float-vec ops were
 * registered only as {@code equal}/{@code notEqual}, the JOML ivec forms
 * had no registration at all, bvec had no bool-returning form, and the
 * array-form {@code !=} required every component to differ instead of
 * any. These tests run the production parser/resolver/evaluator.
 */
class VectorEqualityOperatorContractTest {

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

    private static boolean evaluateToBoolean(String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null, true);
        Expression expression = resolver.resolveExpression(Type.Boolean, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(NO_VARIABLES, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void floatVectorEqualityOperatorsResolveAndEvaluate() throws Exception {
        assertTrue(evaluateToBoolean("vec2(1.0, 2.0) == vec2(1.0, 2.0)"));
        assertFalse(evaluateToBoolean("vec2(1.0, 2.0) == vec2(1.0, 3.0)"));
        // One differing component is enough for !=.
        assertTrue(evaluateToBoolean("vec3(1.0, 2.0, 3.0) != vec3(1.0, 2.0, 4.0)"));
        assertFalse(evaluateToBoolean("vec3(1.0, 2.0, 3.0) != vec3(1.0, 2.0, 3.0)"));
        assertTrue(evaluateToBoolean("vec4(1.0, 2.0, 3.0, 4.0) == vec4(1.0, 2.0, 3.0, 4.0)"));
        // The equal()/notEqual() spellings keep working.
        assertTrue(evaluateToBoolean("equal(vec2(1.0, 2.0), vec2(1.0, 2.0))"));
        assertTrue(evaluateToBoolean("notEqual(vec2(1.0, 2.0), vec2(1.0, 3.0))"));
    }

    @Test
    void intVectorEqualityOperatorsResolveAndEvaluate() throws Exception {
        assertTrue(evaluateToBoolean("ivec2(0, 240) == ivec2(0, 240)"));
        assertFalse(evaluateToBoolean("ivec2(0, 240) == ivec2(0, 241)"));
        assertTrue(evaluateToBoolean("ivec3(1, 2, 3) != ivec3(1, 2, 4)"));
        assertFalse(evaluateToBoolean("ivec4(1, 2, 3, 4) != ivec4(1, 2, 3, 4)"));
    }

    private static Expression arrayConst(Object array) {
        return new Expression() {
            @Override
            public void evaluateTo(FunctionContext ctx, FunctionReturn ret) {
                ret.objectReturn = array;
            }

            @Override
            public void listVariables(Collection<? super VariableExpression> variables) {
            }
        };
    }

    private static boolean evaluateRegistered(String name, Type parameterType, Object left, Object right) {
        TypedFunction fn = IrisFunctions.functions.resolve(name, Type.Boolean).stream()
                .filter(f -> f.getParameters().length == 2
                        && f.getParameters()[0].type().equals(parameterType))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "no bool-returning " + name + " for " + parameterType));
        FunctionReturn ret = new FunctionReturn();
        fn.evaluateTo(new Expression[]{arrayConst(left), arrayConst(right)}, NO_VARIABLES, ret);
        return ret.booleanReturn;
    }

    @Test
    void boolVectorEqualityIsBoolReturningAndAnyDiffer() {
        // No bvec constructor exists to write these as expressions, so
        // resolve the registered forms directly.
        assertTrue(evaluateRegistered("equals", VectorType.B_VEC2,
                new boolean[]{true, false}, new boolean[]{true, false}));
        assertFalse(evaluateRegistered("equals", VectorType.B_VEC2,
                new boolean[]{true, false}, new boolean[]{true, true}));
        // Any differing component makes != true; all-differ is not required.
        assertTrue(evaluateRegistered("notEquals", VectorType.B_VEC2,
                new boolean[]{true, false}, new boolean[]{true, true}));
        assertFalse(evaluateRegistered("notEquals", VectorType.B_VEC3,
                new boolean[]{true, false, true}, new boolean[]{true, false, true}));
    }

    @Test
    void arrayIntVectorNotEqualsIsAnyDiffer() {
        Type ivec2ArrayForm = VectorType.of(Type.Int, 2);
        assertTrue(evaluateRegistered("equals", ivec2ArrayForm,
                new int[]{1, 2}, new int[]{1, 2}));
        assertTrue(evaluateRegistered("notEquals", ivec2ArrayForm,
                new int[]{1, 2}, new int[]{1, 3}));
        assertFalse(evaluateRegistered("notEquals", ivec2ArrayForm,
                new int[]{1, 2}, new int[]{1, 2}));
    }
}
