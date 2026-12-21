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
 * GLSL mixed and truncating ivec constructors were unregistered
 * in IrisFunctions (only the float vec forms exist), so a custom
 * uniform written ivec3(eyeBrightness, 1) or ivec2(eyeBrightness3)
 * failed to resolve and dropped, even though the vec equivalents
 * and the exact-arity/splat ivec forms resolve. These pins resolve
 * and evaluate mixed/truncating shapes over declared ivec2/3/4
 * variables through the real parser + resolver.
 */
class IrisFunctionsMixedIvecConstructorContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "i2", new Vector2i(1, 2),
            "i3", new Vector3i(3, 4, 5),
            "i4", new Vector4i(6, 7, 8, 9),
            "v3", new Vector3f(1.0f, 2.0f, 3.0f));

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
            case "i2" -> VectorType.I_VEC2;
            case "i3" -> VectorType.I_VEC3;
            case "i4" -> VectorType.I_VEC4;
            case "v3" -> VectorType.VEC3;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void mixedForms() throws Exception {
        assertEquals(new Vector3i(1, 2, 10),
                evaluate("ivec3(i2, 10)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector3i(10, 1, 2),
                evaluate("ivec3(10, i2)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector4i(1, 2, 3, 4),
                evaluate("ivec4(i2, i3)", VectorType.I_VEC4).objectReturn);
        assertEquals(new Vector4i(3, 4, 5, 10),
                evaluate("ivec4(i3, 10)", VectorType.I_VEC4).objectReturn);
        assertEquals(new Vector4i(10, 3, 4, 5),
                evaluate("ivec4(10, i3)", VectorType.I_VEC4).objectReturn);
        assertEquals(new Vector4i(1, 2, 1, 2),
                evaluate("ivec4(i2, i2)", VectorType.I_VEC4).objectReturn);
    }

    @Test
    void truncatingAndIdentityForms() throws Exception {
        assertEquals(new Vector2i(3, 4),
                evaluate("ivec2(i3)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector2i(6, 7),
                evaluate("ivec2(i4)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector3i(6, 7, 8),
                evaluate("ivec3(i4)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector2i(10, 3),
                evaluate("ivec2(10, i3)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector3i(3, 4, 5),
                evaluate("ivec3(i3)", VectorType.I_VEC3).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(new Vector3i(1, 2, 3),
                evaluate("ivec3(1, 2, 3)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector2i(7, 7),
                evaluate("ivec2(7)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector4f(1.0f, 2.0f, 3.0f, 4.0f),
                evaluate("vec4(v3, 4.0)", VectorType.VEC4).objectReturn);
        assertEquals(new Vector2f(1.0f, 2.0f),
                evaluate("vec2(v3)", VectorType.VEC2).objectReturn);
    }
}
