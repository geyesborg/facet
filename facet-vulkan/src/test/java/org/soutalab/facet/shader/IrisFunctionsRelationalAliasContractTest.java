package org.soutalab.facet.shader;

import org.joml.Vector2i;
import org.joml.Vector3f;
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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The non-GLSL relational alias spellings ({@code moreThan},
 * {@code lessThanOrEquals}, {@code moreThanOrEquals}) were registered
 * scalar-only, so a custom uniform written
 * {@code lessThanOrEquals(eyeBrightness, ivec2(0, 240))},
 * {@code moreThanOrEquals(eyeBrightness, 0)} or
 * {@code moreThan(sunPosition, vec3(0.0))} failed to resolve and dropped,
 * while the GLSL spellings resolve componentwise and broadcast. The
 * aliases now carry the same vec/ivec and scalar-broadcast forms;
 * mismatched sizes stay refused.
 */
class IrisFunctionsRelationalAliasContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        if (value instanceof Integer i) {
            holder.intReturn = i;
        }
        if (value instanceof Float f) {
            holder.floatReturn = f;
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

    private static Map<String, ConstantExpression> variables() {
        return Map.of(
                "eyeBrightness", constant(VectorType.I_VEC2, new Vector2i(0, 240)),
                "sunPosition", constant(VectorType.VEC3, new Vector3f(0.25f, 0.5f, 0.75f)),
                "heldBlockLightValue", constant(Type.Int, 14));
    }

    @Test
    void ivecAndVecAliasFormsResolve() throws Exception {
        Map<String, ConstantExpression> variables = variables();
        assertArrayEquals(new boolean[]{true, true},
                (boolean[]) evaluate(VectorType.B_VEC2,
                        "lessThanOrEquals(eyeBrightness, ivec2(0, 240))", variables).objectReturn);
        assertArrayEquals(new boolean[]{true, false},
                (boolean[]) evaluate(VectorType.B_VEC2,
                        "lessThanOrEquals(eyeBrightness, ivec2(0, 239))", variables).objectReturn);
        assertArrayEquals(new boolean[]{true, true},
                (boolean[]) evaluate(VectorType.B_VEC2,
                        "moreThanOrEquals(eyeBrightness, ivec2(0, 240))", variables).objectReturn);
        assertArrayEquals(new boolean[]{true, true, true},
                (boolean[]) evaluate(VectorType.B_VEC3,
                        "moreThan(sunPosition, vec3(0.0))", variables).objectReturn);
        assertArrayEquals(new boolean[]{false, true, true},
                (boolean[]) evaluate(VectorType.B_VEC3,
                        "moreThanOrEquals(sunPosition, vec3(0.5))", variables).objectReturn);
    }

    @Test
    void scalarBroadcastAliasFormsResolve() throws Exception {
        Map<String, ConstantExpression> variables = variables();
        assertArrayEquals(new boolean[]{true, false},
                (boolean[]) evaluate(VectorType.B_VEC2,
                        "lessThanOrEquals(eyeBrightness, 0)", variables).objectReturn);
        assertArrayEquals(new boolean[]{false, true},
                (boolean[]) evaluate(VectorType.B_VEC2,
                        "moreThan(eyeBrightness, 0)", variables).objectReturn);
        assertArrayEquals(new boolean[]{true, true},
                (boolean[]) evaluate(VectorType.B_VEC2,
                        "moreThanOrEquals(eyeBrightness, 0)", variables).objectReturn);
        assertArrayEquals(new boolean[]{false, true, true},
                (boolean[]) evaluate(VectorType.B_VEC3,
                        "moreThanOrEquals(sunPosition, 0.5)", variables).objectReturn);
    }

    @Test
    void scalarAliasesUnchangedAndMismatchesRefused() throws Exception {
        Map<String, ConstantExpression> variables = variables();
        assertEquals(true, evaluate(Type.Boolean,
                "lessThanOrEquals(heldBlockLightValue, 15)", variables).booleanReturn);
        assertEquals(true, evaluate(Type.Boolean,
                "moreThan(heldBlockLightValue, 0)", variables).booleanReturn);
        assertThrows(Exception.class, () -> evaluate(VectorType.B_VEC3,
                "moreThan(sunPosition, eyeBrightness)", variables));
    }
}
