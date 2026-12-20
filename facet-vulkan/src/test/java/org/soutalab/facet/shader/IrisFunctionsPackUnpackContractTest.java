package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Collection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * GLSL pack/unpack functions were unregistered in IrisFunctions,
 * so a custom uniform using any of them failed to resolve and
 * dropped. These pins resolve and evaluate all ten forms over
 * declared vec variables through the real parser + resolver.
 * GLSL returns uint; Facet's int carries the same bits.
 */
class IrisFunctionsPackUnpackContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "v2", new Vector2f(0.5f, -0.5f),
            "v4", new Vector4f(1.0f, -1.0f, 0.0f, 0.5f));

    private static final FunctionContext CONTEXT = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            Object value = VARIABLES.get(name);
            if (value == null) {
                return null;
            }
            return new Expression() {
                @Override
                public void evaluateTo(FunctionContext context, FunctionReturn functionReturn) {
                    functionReturn.objectReturn = value;
                }

                @Override
                public void listVariables(Collection<? super VariableExpression> variables) {
                }
            };
        }

        @Override
        public boolean hasVariable(String name) {
            return VARIABLES.containsKey(name);
        }
    };

    private static FunctionReturn evaluate(String source, Type resultType) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> switch (name) {
            case "v2" -> VectorType.VEC2;
            case "v4" -> VectorType.VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void packForms() throws Exception {
        // First component in the least significant bits.
        assertEquals(0x80017FFF, evaluate("packSnorm2x16(vec2(1.0, -1.0))", Type.Int).intReturn);
        assertEquals(0xC0014000, evaluate("packSnorm2x16(v2)", Type.Int).intReturn);
        assertEquals(0x0000FFFF, evaluate("packUnorm2x16(vec2(1.0, 0.0))", Type.Int).intReturn);
        assertEquals(0xFFFF0000, evaluate("packUnorm2x16(vec2(0.0, 1.0))", Type.Int).intReturn);
        // Half bits: 1.0 = 0x3C00, -2.0 = 0xC000.
        assertEquals(0xC0003C00, evaluate("packHalf2x16(vec2(1.0, -2.0))", Type.Int).intReturn);
        assertEquals(0x4000817F, evaluate("packSnorm4x8(v4)", Type.Int).intReturn);
        assertEquals(0xFF8000FF,
                evaluate("packUnorm4x8(vec4(1.0, 0.0, 0.5, 1.0))", Type.Int).intReturn);
        // Out-of-range components clamp.
        assertEquals(0x0000FFFF, evaluate("packUnorm2x16(vec2(2.0, -1.0))", Type.Int).intReturn);
        assertEquals(0x80017FFF, evaluate("packSnorm2x16(vec2(2.0, -2.0))", Type.Int).intReturn);
    }

    @Test
    void unpackForms() throws Exception {
        assertEquals(new Vector2f(1.0f, 0.0f),
                evaluate("unpackSnorm2x16(32767)", VectorType.VEC2).objectReturn);
        assertEquals(new Vector2f(0.0f, 1.0f),
                evaluate("unpackUnorm2x16(-65536)", VectorType.VEC2).objectReturn);
        assertEquals(new Vector2f(1.0f, 0.0f),
                evaluate("unpackHalf2x16(15360)", VectorType.VEC2).objectReturn);
        assertEquals(new Vector4f(1.0f, 0.0f, 0.0f, 0.0f),
                evaluate("unpackSnorm4x8(127)", VectorType.VEC4).objectReturn);
        assertEquals(new Vector4f(1.0f, 1.0f, 1.0f, 1.0f),
                evaluate("unpackUnorm4x8(-1)", VectorType.VEC4).objectReturn);
        // Round trips through the packed int.
        assertEquals(new Vector2f(1.0f, -2.0f),
                evaluate("unpackHalf2x16(packHalf2x16(vec2(1.0, -2.0)))",
                        VectorType.VEC2).objectReturn);
        assertEquals(new Vector4f(1.0f, -1.0f, 0.0f, 64.0f / 127.0f),
                evaluate("unpackSnorm4x8(packSnorm4x8(v4))", VectorType.VEC4).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(1.0f, evaluate("step(0.5, 1.0)", Type.Float).floatReturn);
        assertEquals(new Vector2f(0.5f, 0.5f),
                evaluate("abs(v2)", VectorType.VEC2).objectReturn);
    }
}
