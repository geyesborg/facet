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
 * GLSL floatBitsToUint/uintBitsToFloat were unregistered in
 * IrisFunctions (only the int spellings landed), so a custom
 * uniform using either failed to resolve and dropped. Stareval
 * has no uint type, so int/ivec carries the uint bits, exactly
 * as pack/unpack does. These pins resolve and evaluate both
 * spellings over declared vec/ivec variables through the real
 * parser + resolver, including sign-bit patterns.
 */
class IrisFunctionsFloatBitsToUintContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "v2", new Vector2f(1.0f, -2.0f),
            "v3", new Vector3f(0.5f, -0.0f, 3.25f),
            "v4", new Vector4f(1.0f, 2.0f, -1.0f, 0.0f),
            "i2", new Vector2i(0x3f800000, 0xc0000000),
            "i3", new Vector3i(0x3f000000, 0x80000000, 0x40500000),
            "i4", new Vector4i(0x3f800000, 0x40000000, 0xbf800000, 0));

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
            case "v3" -> VectorType.VEC3;
            case "v4" -> VectorType.VEC4;
            case "i2" -> VectorType.I_VEC2;
            case "i3" -> VectorType.I_VEC3;
            case "i4" -> VectorType.I_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void scalarForms() throws Exception {
        assertEquals(0x3f800000, evaluate("floatBitsToUint(1.0)", Type.Int).intReturn);
        // The sign bit is part of the pattern int carries.
        assertEquals(0xbf800000, evaluate("floatBitsToUint(-1.0)", Type.Int).intReturn);
        assertEquals(0x80000000, evaluate("floatBitsToUint(-0.0)", Type.Int).intReturn);
        assertEquals(1.0f, evaluate("uintBitsToFloat(1065353216)", Type.Float).floatReturn);
        assertEquals(-2.0f,
                evaluate("uintBitsToFloat(floatBitsToUint(-2.0))", Type.Float).floatReturn);
    }

    @Test
    void vecAndIvecForms() throws Exception {
        assertEquals(new Vector2i(0x3f800000, 0xc0000000),
                evaluate("floatBitsToUint(v2)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector3i(0x3f000000, 0x80000000, 0x40500000),
                evaluate("floatBitsToUint(v3)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector4i(0x3f800000, 0x40000000, 0xbf800000, 0),
                evaluate("floatBitsToUint(v4)", VectorType.I_VEC4).objectReturn);
        assertEquals(new Vector2f(1.0f, -2.0f),
                evaluate("uintBitsToFloat(i2)", VectorType.VEC2).objectReturn);
        assertEquals(new Vector3f(0.5f, -0.0f, 3.25f),
                evaluate("uintBitsToFloat(i3)", VectorType.VEC3).objectReturn);
        assertEquals(new Vector4f(1.0f, 2.0f, -1.0f, 0.0f),
                evaluate("uintBitsToFloat(i4)", VectorType.VEC4).objectReturn);
        // Round trip through both spellings is the identity.
        assertEquals(new Vector3f(0.5f, -0.0f, 3.25f),
                evaluate("uintBitsToFloat(floatBitsToUint(v3))", VectorType.VEC3).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(0x3f800000, evaluate("floatBitsToInt(1.0)", Type.Int).intReturn);
        assertEquals(1.0f, evaluate("intBitsToFloat(1065353216)", Type.Float).floatReturn);
        assertEquals(new Vector2i(0x3f800000, 0xc0000000),
                evaluate("floatBitsToInt(v2)", VectorType.I_VEC2).objectReturn);
        assertEquals(1.0f, evaluate("sign(2.5)", Type.Float).floatReturn);
    }
}
