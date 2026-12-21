package org.soutalab.facet.shader;

import org.joml.Vector2i;
import org.joml.Vector3i;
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
 * Int {@code clamp} registers scalar, ivec-ivec-ivec and
 * ivec-scalar-scalar forms, but no mixed-bound mirror, so
 * {@code clamp(cellVec, lowVec, 4)} and
 * {@code clamp(cellVec, 0, highVec)} failed to resolve and
 * dropped the custom uniform, unlike the float clamp
 * mixed-bound mirror. These pins resolve and evaluate the
 * mixed-bound int clamp forms through the real parser +
 * resolver over declared variables, including neighbours;
 * mismatched sizes stay refused.
 */
class IrisFunctionsIntClampMixedBoundContractTest {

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
    void clampIvecIvecScalarResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "cellVec", constant(VectorType.I_VEC3, new Vector3i(-2, 3, 9)),
                "lowVec", constant(VectorType.I_VEC3, new Vector3i(0, 1, 2)),
                "cap", constant(Type.Int, 4));
        assertEquals(new Vector3i(0, 3, 4),
                evaluate(VectorType.I_VEC3, "clamp(cellVec, lowVec, cap)", variables).objectReturn);
    }

    @Test
    void clampIvecScalarIvecResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "cellVec", constant(VectorType.I_VEC3, new Vector3i(-2, 3, 9)),
                "floor", constant(Type.Int, 0),
                "highVec", constant(VectorType.I_VEC3, new Vector3i(3, 1, 6)));
        assertEquals(new Vector3i(0, 1, 6),
                evaluate(VectorType.I_VEC3, "clamp(cellVec, floor, highVec)", variables).objectReturn);
    }

    @Test
    void clampMixedBoundIvec2AndIvec4Resolve() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "pos", constant(VectorType.I_VEC2, new Vector2i(7, -3)),
                "posLow", constant(VectorType.I_VEC2, new Vector2i(0, 1)),
                "quad", constant(VectorType.I_VEC4, new Vector4i(-2, 3, 9, 1)),
                "quadHigh", constant(VectorType.I_VEC4, new Vector4i(2, 2, 4, 0)));
        assertEquals(new Vector2i(4, 1),
                evaluate(VectorType.I_VEC2, "clamp(pos, posLow, 4)", variables).objectReturn);
        assertEquals(new Vector4i(0, 2, 4, 0),
                evaluate(VectorType.I_VEC4, "clamp(quad, 0, quadHigh)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "cellVec", constant(VectorType.I_VEC3, new Vector3i(-2, 3, 9)),
                "lowVec", constant(VectorType.I_VEC3, new Vector3i(0, 1, 2)),
                "highVec", constant(VectorType.I_VEC3, new Vector3i(3, 1, 6)),
                "phase", constant(Type.Int, 7));
        assertEquals(4, evaluate(Type.Int, "clamp(phase, 0, 4)", variables).intReturn);
        assertEquals(new Vector3i(0, 3, 4),
                evaluate(VectorType.I_VEC3, "clamp(cellVec, 0, 4)", variables).objectReturn);
        assertEquals(new Vector3i(0, 1, 6),
                evaluate(VectorType.I_VEC3, "clamp(cellVec, lowVec, highVec)", variables).objectReturn);
    }

    @Test
    void mismatchedSizesStayRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "cellVec", constant(VectorType.I_VEC3, new Vector3i(-2, 3, 9)),
                "pos", constant(VectorType.I_VEC2, new Vector2i(7, -3)),
                "flag", constant(Type.Boolean, true));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.I_VEC3, "clamp(cellVec, pos, 4)", variables));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.I_VEC3, "clamp(cellVec, flag, 4)", variables));
    }
}
