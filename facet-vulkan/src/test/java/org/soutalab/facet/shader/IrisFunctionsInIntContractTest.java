package org.soutalab.facet.shader;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.ConstantExpression;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OptiFine {@code in(value, candidates...)} was registered only
 * for float (the in-tree TODO beside it says "also for other
 * types"), so an int custom uniform such as
 * {@code in(biome, 1, 2, 3)} had no exact int form and could
 * only resolve through float casts, which collapse distinct
 * ints above 2^24. These pins resolve and evaluate the int
 * form through the real parser + resolver over declared
 * variables, including the float neighbour; a vector value
 * and a lone value stay refused.
 */
class IrisFunctionsInIntContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        if (value instanceof Integer i) {
            holder.intReturn = i;
        }
        if (value instanceof Float f) {
            holder.floatReturn = f;
        }
        if (value instanceof Boolean b) {
            holder.booleanReturn = b;
        }
        return type.createConstant(holder);
    }

    private static boolean evaluate(String source,
                                    Map<String, ConstantExpression> variables) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = variables.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(Type.Boolean, element);
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                return variables.get(name);
            }

            @Override
            public boolean hasVariable(String name) {
                return variables.containsKey(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void intMatchResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "biome", constant(Type.Int, 2));
        assertTrue(evaluate("in(biome, 1, 2, 3)", variables));
        assertTrue(evaluate("in(biome, 2)", variables));
    }

    @Test
    void intNoMatchIsFalse() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "biome", constant(Type.Int, 7),
                "other", constant(Type.Int, 9));
        assertFalse(evaluate("in(biome, 1, 2, 3)", variables));
        assertFalse(evaluate("in(biome, other, 8)", variables));
        assertTrue(evaluate("in(biome, other, 7)", variables));
    }

    @Test
    void intComparisonIsExactAboveFloatPrecision() throws Exception {
        // 16777217 is not representable as a float; through the
        // float form it collapses onto 16777216 and would match.
        Map<String, ConstantExpression> variables = Map.of(
                "big", constant(Type.Int, 16777217));
        assertFalse(evaluate("in(big, 16777216, 16777218)", variables));
        assertTrue(evaluate("in(big, 16777216, big)", variables));
    }

    @Test
    void floatNeighbourUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "level", constant(Type.Float, 1.5f));
        assertTrue(evaluate("in(level, 0.5, 1.5, 2.5)", variables));
        assertFalse(evaluate("in(level, 0.5, 2.5)", variables));
    }

    @Test
    void vectorAndLoneValueStayRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "biome", constant(Type.Int, 2),
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 3.0f)));
        assertThrows(Exception.class, () -> evaluate("in(sunVec, 1, 2)", variables));
        assertThrows(Exception.class, () -> evaluate("in(biome)", variables));
    }
}
