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
 * {@code mod} / {@code fmod} have scalar, vec-vec/ivec-ivec
 * and vec-scalar/ivec-scalar divisor forms, but no
 * scalar-first mirror, so {@code mod(360.0, angles)} /
 * {@code mod(240, cell)} / {@code fmod(1.0, sunVec)} failed
 * to resolve and dropped the custom uniform, unlike min/max
 * which have scalar-first forms. These pins resolve and
 * evaluate the scalar-first forms through the real parser +
 * resolver over declared variables, including neighbours;
 * a bool input stays refused.
 */
class IrisFunctionsModFmodScalarFirstContractTest {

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
    void modScalarFirstVecResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "angles", constant(VectorType.VEC3, new Vector3f(3.0f, 4.0f, -3.0f)),
                "pos", constant(VectorType.VEC2, new Vector2f(2.0f, -2.0f)));
        assertEquals(new Vector3f(1.0f, 2.0f, -2.0f),
                evaluate(VectorType.VEC3, "mod(10.0, angles)", variables).objectReturn);
        assertEquals(new Vector2f(1.5f, -0.5f),
                evaluate(VectorType.VEC2, "mod(7.5, pos)", variables).objectReturn);
    }

    @Test
    void modScalarFirstIvecResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "cell", constant(VectorType.I_VEC2, new Vector2i(90, 7)),
                "level", constant(Type.Int, -10),
                "dims", constant(VectorType.I_VEC3, new Vector3i(3, -3, 0)));
        assertEquals(new Vector2i(60, 2),
                evaluate(VectorType.I_VEC2, "mod(240, cell)", variables).objectReturn);
        // Zero int divisor reads 0, like the ivec-ivec form.
        assertEquals(new Vector3i(2, -1, 0),
                evaluate(VectorType.I_VEC3, "mod(level, dims)", variables).objectReturn);
    }

    @Test
    void fmodScalarFirstResolves() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(3.0f, 4.0f, -3.0f)),
                "cell", constant(VectorType.I_VEC2, new Vector2i(90, 0)),
                "quad", constant(VectorType.VEC4, new Vector4f(3.0f, 4.0f, 6.0f, 9.0f)));
        assertEquals(new Vector3f(1.0f, 2.0f, -2.0f),
                evaluate(VectorType.VEC3, "fmod(10.0, sunVec)", variables).objectReturn);
        assertEquals(new Vector4f(1.0f, 2.0f, 4.0f, 1.0f),
                evaluate(VectorType.VEC4, "fmod(10.0, quad)", variables).objectReturn);
        assertEquals(new Vector2i(60, 0),
                evaluate(VectorType.I_VEC2, "fmod(240, cell)", variables).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(7.5f, -7.5f, 10.0f)),
                "cell", constant(VectorType.I_VEC2, new Vector2i(240, -10)),
                "dims", constant(VectorType.I_VEC2, new Vector2i(90, 3)));
        assertEquals(1.0f, evaluate(Type.Float, "mod(10.0, 3.0)", variables).floatReturn);
        assertEquals(60, evaluate(Type.Int, "mod(240, 90)", variables).intReturn);
        assertEquals(new Vector3f(1.5f, 0.5f, 0.0f),
                evaluate(VectorType.VEC3, "mod(sunVec, 2.0)", variables).objectReturn);
        assertEquals(new Vector2i(60, 2),
                evaluate(VectorType.I_VEC2, "mod(cell, dims)", variables).objectReturn);
        assertEquals(new Vector3f(1.5f, 0.5f, 0.0f),
                evaluate(VectorType.VEC3, "fmod(sunVec, vec3(2.0, 2.0, 2.0))", variables).objectReturn);
    }

    @Test
    void boolInputStaysRefused() {
        Map<String, ConstantExpression> variables = Map.of(
                "sunVec", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 3.0f)),
                "flag", constant(Type.Boolean, true));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "mod(flag, sunVec)", variables));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "fmod(sunVec, flag)", variables));
    }
}
