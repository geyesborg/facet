package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.joml.Vector4i;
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
 * {@code floor} / {@code ceil} / {@code round} each have a
 * float-to-int scalar form beside the float/vec forms, so an
 * int custom uniform can take {@code floor(x)}, but
 * {@code trunc} registered only float/vec forms, so an int
 * uniform fed {@code trunc(x)} and an ivec uniform fed
 * {@code trunc(sunVec)} failed to resolve and dropped.
 * These pins resolve and evaluate the int-return trunc
 * forms through the real parser + resolver over declared
 * variables, including neighbours; a bool input stays
 * refused.
 */
class IrisFunctionsTruncIntContractTest {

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

    private static FunctionReturn evaluate(Type target, String source,
                                           Map<String, ConstantExpression> variables) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = variables.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(target, element);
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

    @Test
    void truncScalarIntResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "phase", constant(Type.Float, -2.75f));
        assertEquals(-2, evaluate(Type.Int, "trunc(phase)", variables).intReturn);
        assertEquals(2, evaluate(Type.Int, "trunc(2.75)", variables).intReturn);
        assertEquals(0, evaluate(Type.Int, "trunc(-0.5)", variables).intReturn);
    }

    @Test
    void truncVecToIvecResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(2.75f, -2.75f, 0.5f)),
                "pos", constant(VectorType.VEC2, new Vector2f(-1.25f, 3.99f)));
        assertEquals(new Vector3i(2, -2, 0),
                evaluate(VectorType.I_VEC3, "trunc(sunVec)", variables).objectReturn);
        assertEquals(new Vector2i(-1, 3),
                evaluate(VectorType.I_VEC2, "trunc(pos)", variables).objectReturn);
    }

    @Test
    void truncVec4ToIvec4Resolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "quad", constant(VectorType.VEC4, new Vector4f(1.5f, -1.5f, 240.9f, -240.9f)));
        assertEquals(new Vector4i(1, -1, 240, -240),
                evaluate(VectorType.I_VEC4, "trunc(quad)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(2.75f, -2.75f, 0.5f)),
                "phase", constant(Type.Float, -2.75f));
        assertEquals(-2.0f, evaluate(Type.Float, "trunc(phase)", variables).floatReturn);
        assertEquals(new Vector3f(2.0f, -2.0f, 0.0f),
                evaluate(VectorType.VEC3, "trunc(sunVec)", variables).objectReturn);
        assertEquals(-3, evaluate(Type.Int, "floor(phase)", variables).intReturn);
        assertEquals(-2, evaluate(Type.Int, "ceil(phase)", variables).intReturn);
    }

    @Test
    void boolInputStaysRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "flag", constant(Type.Boolean, true));
        assertThrows(Exception.class,
                () -> evaluate(Type.Int, "trunc(flag)", variables));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.I_VEC3, "trunc(flag)", variables));
    }
}
