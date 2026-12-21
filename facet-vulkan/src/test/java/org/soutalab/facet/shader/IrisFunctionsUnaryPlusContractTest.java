package org.soutalab.facet.shader;

import org.joml.Vector3f;
import org.joml.Vector3i;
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
 * GLSL unary plus in custom uniform expressions. {@code IrisOptions}
 * registered unary {@code !} and {@code -} but no unary {@code +},
 * and {@code IrisFunctions} registered {@code negate} with no
 * identity form beside it, so a uniform written
 * {@code +temperature}, {@code a + +b} or {@code vec2(+x, -y)}
 * failed to parse and the whole uniform was dropped. These pins
 * resolve and evaluate the identity form through the real parser +
 * resolver over declared int/float/vec/ivec variables (the operand
 * kinds {@code negate} has), including the binary-plus and negate
 * neighbours; bool operands stay refused, as in GLSL.
 */
class IrisFunctionsUnaryPlusContractTest {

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

    @Test
    void scalarUnaryPlus() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "temperature", constant(Type.Float, -2.5f),
                "biomeId", constant(Type.Int, 7));
        assertEquals(-2.5f, evaluate(Type.Float,
                "+temperature", variables).floatReturn, "+temperature");
        assertEquals(7, evaluate(Type.Int,
                "+biomeId", variables).intReturn);
        // After a binary operator and inside a call argument list.
        assertEquals(1.5f, evaluate(Type.Float,
                "temperature + +4.0", variables).floatReturn, "temperature + +4.0");
        assertEquals(3.0f, evaluate(Type.Float,
                "max(+temperature, 3.0)", variables).floatReturn, "max(+temperature, 3.0)");
        // Stacked unary operators compose with negate.
        assertEquals(2.5f, evaluate(Type.Float,
                "-+temperature", variables).floatReturn, "-+temperature");
        assertEquals(2.5f, evaluate(Type.Float,
                "+-temperature", variables).floatReturn, "+-temperature");
    }

    @Test
    void vectorUnaryPlus() throws Exception {
        Vector3f sun = new Vector3f(0.25f, -0.5f, 1.0f);
        Vector3i cell = new Vector3i(1, -2, 3);
        Map<String, ConstantExpression> variables = Map.of(
                "sunPosition", constant(VectorType.VEC3, sun),
                "cellPos", constant(VectorType.I_VEC3, cell));
        Vector3f vec = (Vector3f) evaluate(VectorType.VEC3,
                "+sunPosition", variables).objectReturn;
        assertEquals(sun, vec);
        // Identity, but a fresh result: mutating it must not write
        // through into the declared variable's vector.
        assertNotSame(sun, vec);
        Vector3i ivec = (Vector3i) evaluate(VectorType.I_VEC3,
                "+cellPos", variables).objectReturn;
        assertEquals(cell, ivec);
        assertNotSame(cell, ivec);
    }

    @Test
    void binaryPlusAndNegateNeighboursUnchanged() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "temperature", constant(Type.Float, -2.5f),
                "biomeId", constant(Type.Int, 7));
        assertEquals(1.5f, evaluate(Type.Float,
                "temperature + 4.0", variables).floatReturn);
        assertEquals(2.5f, evaluate(Type.Float,
                "-temperature", variables).floatReturn);
        assertEquals(-7, evaluate(Type.Int,
                "-biomeId", variables).intReturn);
        assertEquals(9, evaluate(Type.Int,
                "biomeId + 2", variables).intReturn);
    }

    @Test
    void boolOperandsRefuse() {
        Map<String, ConstantExpression> variables = Map.of(
                "isRaining", constant(Type.Boolean, true));
        assertThrows(Exception.class, () -> evaluate(Type.Boolean,
                "+isRaining", variables));
        assertThrows(Exception.class, () -> evaluate(Type.Boolean,
                "+true", Map.of()));
    }
}
