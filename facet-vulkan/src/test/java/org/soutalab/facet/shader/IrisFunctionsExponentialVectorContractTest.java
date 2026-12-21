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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL exponential vector forms. The scalar forms and
 * {@code pow(vecN, vecN)}/{@code log(vecN, vecN)} resolved, but
 * {@code sqrt(sunVec)} and friends over a declared vecN failed
 * to resolve and dropped the custom uniform, unlike
 * {@code sign}/{@code fract}/{@code round} which have vec forms.
 * These pins resolve and evaluate the vec forms through the
 * real parser + resolver over declared variables, including
 * the scalar neighbours; ivec input stays refused.
 */
class IrisFunctionsExponentialVectorContractTest {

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

    private static void assertVec3Close(Vector3f expected, Object actual) {
        Vector3f v = (Vector3f) actual;
        assertEquals(expected.x, v.x, 1e-6f);
        assertEquals(expected.y, v.y, 1e-6f);
        assertEquals(expected.z, v.z, 1e-6f);
    }

    @Test
    void expLogVec3() throws Exception {
        Vector3f values = new Vector3f(0.0f, 1.0f, 2.0f);
        Map<String, ConstantExpression> variables = Map.of(
                "values", constant(VectorType.VEC3, values));
        Object exp = evaluate(VectorType.VEC3, "exp(values)", variables).objectReturn;
        assertVec3Close(new Vector3f(1.0f, (float) Math.E, (float) (Math.E * Math.E)), exp);
        assertNotSame(values, exp);
        assertVec3Close(new Vector3f(0.0f, (float) Math.log(2.0), (float) Math.log(4.0)),
                evaluate(VectorType.VEC3, "log(vec3(1.0, 2.0, 4.0))", variables).objectReturn);
    }

    @Test
    void exp2Log2Vec2Vec4() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "pair", constant(VectorType.VEC2, new Vector2f(0.0f, 3.0f)),
                "quad", constant(VectorType.VEC4, new Vector4f(1.0f, 2.0f, 4.0f, 8.0f)));
        Vector2f exp2 = (Vector2f) evaluate(VectorType.VEC2, "exp2(pair)", variables).objectReturn;
        assertEquals(1.0f, exp2.x, 1e-6f);
        assertEquals(8.0f, exp2.y, 1e-6f);
        Vector4f log2 = (Vector4f) evaluate(VectorType.VEC4, "log2(quad)", variables).objectReturn;
        assertEquals(0.0f, log2.x, 1e-6f);
        assertEquals(1.0f, log2.y, 1e-6f);
        assertEquals(2.0f, log2.z, 1e-6f);
        assertEquals(3.0f, log2.w, 1e-6f);
    }

    @Test
    void sqrtInversesqrtLog10Exp10Vec3() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "squares", constant(VectorType.VEC3, new Vector3f(1.0f, 4.0f, 9.0f)),
                "small", constant(VectorType.VEC3, new Vector3f(0.0f, 1.0f, 2.0f)));
        assertVec3Close(new Vector3f(1.0f, 2.0f, 3.0f),
                evaluate(VectorType.VEC3, "sqrt(squares)", variables).objectReturn);
        assertVec3Close(new Vector3f(1.0f, 0.5f, 1.0f / 3.0f),
                evaluate(VectorType.VEC3, "inversesqrt(squares)", variables).objectReturn);
        assertVec3Close(new Vector3f(0.0f, 1.0f, 2.0f),
                evaluate(VectorType.VEC3, "log10(vec3(1.0, 10.0, 100.0))", variables).objectReturn);
        assertVec3Close(new Vector3f(1.0f, 10.0f, 100.0f),
                evaluate(VectorType.VEC3, "exp10(small)", variables).objectReturn);
    }

    @Test
    void existingNeighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "four", constant(Type.Float, 4.0f),
                "base", constant(VectorType.VEC3, new Vector3f(2.0f, 3.0f, 4.0f)),
                "other", constant(VectorType.VEC3, new Vector3f(2.0f, 2.0f, 0.5f)));
        assertEquals(2.0f, evaluate(Type.Float, "sqrt(four)", variables).floatReturn, 1e-6f);
        assertVec3Close(new Vector3f(4.0f, 9.0f, 2.0f),
                evaluate(VectorType.VEC3, "pow(base, other)", variables).objectReturn);
    }

    @Test
    void ivecInputStaysRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "cellVec", constant(VectorType.I_VEC3, new Vector3i(1, 4, 9)));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC3,
                "sqrt(cellVec)", variables));
    }
}
