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
 * {@code floor} / {@code ceil} / {@code round} vec-to-ivec
 * forms and the {@code trunc} int-return forms are covered
 * separately, and {@code roundEven} already has float, vec
 * and float-to-int scalar forms, but no vec-to-ivec mirror,
 * so an ivec custom uniform fed {@code roundEven(sunVec)}
 * failed to resolve and dropped. These pins resolve and
 * evaluate the vec-to-ivec roundEven forms (ties to even)
 * through the real parser + resolver over declared
 * variables, including neighbours; a bool input stays
 * refused.
 */
class IrisFunctionsRoundEvenIvecContractTest {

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
    void roundEvenVec3ToIvec3Resolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(2.5f, 3.5f, -2.5f)));
        assertEquals(new Vector3i(2, 4, -2),
                evaluate(VectorType.I_VEC3, "roundEven(sunVec)", variables).objectReturn);
    }

    @Test
    void roundEvenVec2ToIvec2Resolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "pos", constant(VectorType.VEC2, new Vector2f(0.5f, 1.5f)));
        assertEquals(new Vector2i(0, 2),
                evaluate(VectorType.I_VEC2, "roundEven(pos)", variables).objectReturn);
    }

    @Test
    void roundEvenVec4ToIvec4Resolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "quad", constant(VectorType.VEC4, new Vector4f(4.5f, -3.5f, 240.4f, -240.6f)));
        assertEquals(new Vector4i(4, -4, 240, -241),
                evaluate(VectorType.I_VEC4, "roundEven(quad)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(2.5f, 3.5f, -2.5f)),
                "phase", constant(Type.Float, 2.5f));
        assertEquals(2.0f, evaluate(Type.Float, "roundEven(phase)", variables).floatReturn);
        assertEquals(2, evaluate(Type.Int, "roundEven(phase)", variables).intReturn);
        assertEquals(new Vector3f(2.0f, 4.0f, -2.0f),
                evaluate(VectorType.VEC3, "roundEven(sunVec)", variables).objectReturn);
        assertEquals(3, evaluate(Type.Int, "round(phase)", variables).intReturn);
    }

    @Test
    void boolInputStaysRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "flag", constant(Type.Boolean, true));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.I_VEC3, "roundEven(flag)", variables));
    }
}
