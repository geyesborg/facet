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
 * {@code fma} registers scalar and vec-vec-vec forms, but
 * no scalar-broadcast mirror, so {@code fma(sunVec,
 * scaleVec, bias)} and {@code fma(sunVec, gain, bias)}
 * failed to resolve and dropped the custom uniform, unlike
 * {@code mix(vec, vec, float)} and {@code clamp(vec, float,
 * float)} which broadcast a scalar. These pins resolve and
 * evaluate the broadcast fma forms through the real parser
 * + resolver over declared variables, including neighbours;
 * mismatched sizes stay refused.
 */
class IrisFunctionsFmaScalarBroadcastContractTest {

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
    void fmaVecVecScalarResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, -3.0f)),
                "scaleVec", constant(VectorType.VEC3, new Vector3f(2.0f, 0.5f, 4.0f)),
                "bias", constant(Type.Float, 0.25f));
        assertEquals(new Vector3f(2.25f, 1.25f, -11.75f),
                evaluate(VectorType.VEC3, "fma(sunVec, scaleVec, bias)", variables).objectReturn);
    }

    @Test
    void fmaVecScalarScalarResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, -3.0f)),
                "gain", constant(Type.Float, 2.0f),
                "bias", constant(Type.Float, 0.5f));
        assertEquals(new Vector3f(2.5f, 4.5f, -5.5f),
                evaluate(VectorType.VEC3, "fma(sunVec, gain, bias)", variables).objectReturn);
    }

    @Test
    void fmaBroadcastVec2AndVec4Resolve() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "pos", constant(VectorType.VEC2, new Vector2f(3.0f, -1.0f)),
                "quad", constant(VectorType.VEC4, new Vector4f(1.0f, 2.0f, 3.0f, 4.0f)),
                "quadScale", constant(VectorType.VEC4, new Vector4f(2.0f, 2.0f, 2.0f, 2.0f)));
        assertEquals(new Vector2f(7.0f, -1.0f),
                evaluate(VectorType.VEC2, "fma(pos, 2.0, 1.0)", variables).objectReturn);
        assertEquals(new Vector4f(1.5f, 3.5f, 5.5f, 7.5f),
                evaluate(VectorType.VEC4, "fma(quad, quadScale, -0.5)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, -3.0f)),
                "scaleVec", constant(VectorType.VEC3, new Vector3f(2.0f, 0.5f, 4.0f)),
                "biasVec", constant(VectorType.VEC3, new Vector3f(0.25f, 0.25f, 0.25f)),
                "phase", constant(Type.Float, 1.5f));
        assertEquals(3.25f, evaluate(Type.Float, "fma(phase, 2.0, 0.25)", variables).floatReturn);
        assertEquals(new Vector3f(2.25f, 1.25f, -11.75f),
                evaluate(VectorType.VEC3, "fma(sunVec, scaleVec, biasVec)", variables).objectReturn);
        assertEquals(new Vector3f(1.5f, 1.25f, 0.5f),
                evaluate(VectorType.VEC3, "mix(sunVec, scaleVec, 0.5)", variables).objectReturn);
    }

    @Test
    void mismatchedSizesStayRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, -3.0f)),
                "pos", constant(VectorType.VEC2, new Vector2f(3.0f, -1.0f)),
                "flag", constant(Type.Boolean, true));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "fma(sunVec, pos, 0.5)", variables));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "fma(sunVec, flag, 0.5)", variables));
    }
}
