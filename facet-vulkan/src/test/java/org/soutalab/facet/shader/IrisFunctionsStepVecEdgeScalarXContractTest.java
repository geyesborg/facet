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
 * {@code step} registers scalar, scalar-edge vec-x and
 * vec-vec forms, but no vec-edge scalar-x mirror, so
 * {@code step(edgeVec, phase)} failed to resolve and
 * dropped the custom uniform, unlike
 * {@code step(float, vecN)} which is registered. These
 * pins resolve and evaluate the vec-edge scalar-x step
 * form through the real parser + resolver over declared
 * variables, including the equal-edge boundary and
 * neighbours; mismatched sizes stay refused.
 */
class IrisFunctionsStepVecEdgeScalarXContractTest {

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
    void stepVec3ScalarResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "edgeVec", constant(VectorType.VEC3, new Vector3f(0.0f, 0.5f, 1.0f)),
                "phase", constant(Type.Float, 0.5f));
        assertEquals(new Vector3f(1.0f, 1.0f, 0.0f),
                evaluate(VectorType.VEC3, "step(edgeVec, phase)", variables).objectReturn);
    }

    @Test
    void stepVec2AndVec4EdgesResolve() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "edge2", constant(VectorType.VEC2, new Vector2f(0.25f, 0.75f)),
                "edge4", constant(VectorType.VEC4, new Vector4f(0.0f, 0.5f, 1.0f, 2.0f)));
        assertEquals(new Vector2f(1.0f, 0.0f),
                evaluate(VectorType.VEC2, "step(edge2, 0.5)", variables).objectReturn);
        assertEquals(new Vector4f(1.0f, 1.0f, 1.0f, 0.0f),
                evaluate(VectorType.VEC4, "step(edge4, 1.0)", variables).objectReturn);
    }

    @Test
    void stepEqualEdgeComponentKeepsBoundary() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "edgeVec", constant(VectorType.VEC3, new Vector3f(0.5f, 0.5f, 0.5f)),
                "phase", constant(Type.Float, 0.5f));
        assertEquals(new Vector3f(1.0f, 1.0f, 1.0f),
                evaluate(VectorType.VEC3, "step(edgeVec, phase)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "edgeVec", constant(VectorType.VEC3, new Vector3f(0.0f, 0.5f, 1.0f)),
                "blendVec", constant(VectorType.VEC3, new Vector3f(0.0f, 0.5f, 1.0f)),
                "phase", constant(Type.Float, 0.5f));
        assertEquals(1.0f, evaluate(Type.Float, "step(0.5, phase)", variables).floatReturn);
        assertEquals(new Vector3f(0.0f, 1.0f, 1.0f),
                evaluate(VectorType.VEC3, "step(0.5, blendVec)", variables).objectReturn);
        assertEquals(new Vector3f(1.0f, 1.0f, 1.0f),
                evaluate(VectorType.VEC3, "step(edgeVec, blendVec)", variables).objectReturn);
    }

    @Test
    void mismatchedSizesStayRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "edge2", constant(VectorType.VEC2, new Vector2f(0.0f, 0.0f)),
                "flag", constant(Type.Boolean, true));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "step(edge2, 0.5)", variables));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "step(edge2, flag)", variables));
    }
}
