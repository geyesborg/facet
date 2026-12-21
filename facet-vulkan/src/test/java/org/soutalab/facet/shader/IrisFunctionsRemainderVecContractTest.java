package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector3i;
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
 * The {@code %} operator maps to {@code remainder}, and the
 * int/ivec forms cover ivec-ivec, ivec-scalar and
 * scalar-ivec, but float {@code remainder} was scalar-only,
 * so {@code sunVec % divisorVec}, {@code sunVec % 2.0} and
 * {@code 1.0 % sunVec} failed to resolve and dropped the
 * custom uniform, unlike divide/add/subtract/multiply which
 * have every vec form. These pins resolve and evaluate the
 * float vec remainder forms through the real parser +
 * resolver over declared variables, including neighbours;
 * mismatched sizes stay refused.
 */
class IrisFunctionsRemainderVecContractTest {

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
    void remainderVec3Vec3Resolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(5.5f, -5.5f, 7.0f)),
                "divisorVec", constant(VectorType.VEC3, new Vector3f(2.0f, 2.0f, 3.0f)));
        assertEquals(new Vector3f(1.5f, -1.5f, 1.0f),
                evaluate(VectorType.VEC3, "sunVec % divisorVec", variables).objectReturn);
    }

    @Test
    void remainderVec2ScalarResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "pos", constant(VectorType.VEC2, new Vector2f(5.5f, -1.5f)),
                "phase", constant(Type.Float, 2.0f));
        assertEquals(new Vector2f(1.5f, -1.5f),
                evaluate(VectorType.VEC2, "remainder(pos, phase)", variables).objectReturn);
    }

    @Test
    void remainderScalarVec4Resolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "phase", constant(Type.Float, 7.5f),
                "quad", constant(VectorType.VEC4, new Vector4f(2.0f, -3.0f, 4.0f, 5.0f)));
        assertEquals(new Vector4f(1.5f, 1.5f, 3.5f, 2.5f),
                evaluate(VectorType.VEC4, "phase % quad", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "phase", constant(Type.Float, 5.5f),
                "cell", constant(VectorType.I_VEC3, new Vector3i(7, -7, 8)),
                "sunVec", constant(VectorType.VEC3, new Vector3f(5.5f, -5.5f, 7.0f)));
        assertEquals(1.5f, evaluate(Type.Float, "phase % 2.0", variables).floatReturn);
        assertEquals(new Vector3i(1, -1, 2),
                evaluate(VectorType.I_VEC3, "cell % 3", variables).objectReturn);
        assertEquals(new Vector3f(2.75f, -2.75f, 3.5f),
                evaluate(VectorType.VEC3, "sunVec / 2.0", variables).objectReturn);
    }

    @Test
    void mismatchedSizesStayRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(5.5f, -5.5f, 7.0f)),
                "pos", constant(VectorType.VEC2, new Vector2f(2.0f, 2.0f)));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "sunVec % pos", variables));
    }
}
