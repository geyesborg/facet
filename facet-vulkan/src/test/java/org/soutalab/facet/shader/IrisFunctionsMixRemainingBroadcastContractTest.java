package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Remaining broadcast {@code mix} forms. Every other endpoint/selector
 * combination resolves — vec/vec/scalar, vec/vec/vec, scalar/scalar/vec,
 * vec/scalar/scalar, scalar/vec/scalar, and the bool-selector forms —
 * but {@code mix(vecN, float, vecN)} and {@code mix(float, vecN, vecN)}
 * were unregistered, so a custom uniform blending toward or away from
 * a scalar with a per-component factor dropped. These pins resolve and
 * evaluate both forms through the real parser + resolver over declared
 * vec/float variables; mismatched selector sizes stay refused.
 */
class IrisFunctionsMixRemainingBroadcastContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        if (value instanceof Float f) {
            holder.floatReturn = f;
        }
        return type.createConstant(holder);
    }

    private static FunctionReturn evaluate(Type targetType, String source,
                                           Map<String, ConstantExpression> variables) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = variables.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(targetType, element);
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
        return functionReturn;
    }

    private static Map<String, ConstantExpression> variables() {
        return Map.of(
                "colour", constant(VectorType.VEC3, new Vector3f(0.0f, 10.0f, 20.0f)),
                "pair", constant(VectorType.VEC2, new Vector2f(0.0f, 10.0f)),
                "quad", constant(VectorType.VEC4, new Vector4f(0.0f, 10.0f, 20.0f, 30.0f)),
                "factor", constant(VectorType.VEC3, new Vector3f(0.0f, 0.5f, 1.0f)),
                "pairFactor", constant(VectorType.VEC2, new Vector2f(0.0f, 1.0f)),
                "quadFactor", constant(VectorType.VEC4, new Vector4f(0.0f, 0.5f, 1.0f, 0.25f)),
                "scalar", constant(Type.Float, 100.0f));
    }

    @Test
    void vecScalarVecSelectorBroadcasts() throws Exception {
        assertEquals(new Vector3f(0.0f, 55.0f, 100.0f),
                evaluate(VectorType.VEC3, "mix(colour, scalar, factor)", variables()).objectReturn);
        assertEquals(new Vector2f(0.0f, 100.0f),
                evaluate(VectorType.VEC2, "mix(pair, scalar, pairFactor)", variables()).objectReturn);
        assertEquals(new Vector4f(0.0f, 55.0f, 100.0f, 47.5f),
                evaluate(VectorType.VEC4, "mix(quad, scalar, quadFactor)", variables()).objectReturn);
    }

    @Test
    void scalarVecVecSelectorBroadcasts() throws Exception {
        assertEquals(new Vector3f(100.0f, 55.0f, 20.0f),
                evaluate(VectorType.VEC3, "mix(scalar, colour, factor)", variables()).objectReturn);
        assertEquals(new Vector2f(100.0f, 10.0f),
                evaluate(VectorType.VEC2, "mix(scalar, pair, pairFactor)", variables()).objectReturn);
        assertEquals(new Vector4f(100.0f, 55.0f, 20.0f, 82.5f),
                evaluate(VectorType.VEC4, "mix(scalar, quad, quadFactor)", variables()).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(new Vector3f(50.0f, 55.0f, 60.0f),
                evaluate(VectorType.VEC3, "mix(colour, vec3(100.0), 0.5)", variables()).objectReturn);
        assertEquals(new Vector3f(50.0f, 55.0f, 60.0f),
                evaluate(VectorType.VEC3, "mix(scalar, colour, 0.5)", variables()).objectReturn);
        assertEquals(new Vector3f(0.0f, 50.0f, 100.0f),
                evaluate(VectorType.VEC3, "mix(0.0, scalar, factor)", variables()).objectReturn);
    }

    @Test
    void mismatchedSelectorSizeRefuses() {
        assertThrows(Exception.class, () ->
                evaluate(VectorType.VEC3, "mix(colour, scalar, pairFactor)", variables()));
        assertThrows(Exception.class, () ->
                evaluate(VectorType.VEC3, "mix(scalar, colour, pairFactor)", variables()));
    }
}
