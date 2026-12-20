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
 * GLSL ldexp(genType, genIType) was unregistered in
 * IrisFunctions, so a custom uniform using it failed to resolve
 * and dropped. These pins resolve and evaluate the scalar and
 * vec/ivec forms over declared vec/ivec variables through the
 * real parser + resolver.
 */
class IrisFunctionsLdexpContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "v2", new Vector2f(1.5f, -2.0f),
            "iv2", new Vector2i(3, -1),
            "v3", new Vector3f(0.5f, 1.0f, -0.25f),
            "iv3", new Vector3i(1, 0, 4),
            "v4", new Vector4f(1.0f, 2.0f, 3.0f, 0.125f),
            "iv4", new Vector4i(-2, 2, -3, 3));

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
            case "iv2" -> VectorType.I_VEC2;
            case "v3" -> VectorType.VEC3;
            case "iv3" -> VectorType.I_VEC3;
            case "v4" -> VectorType.VEC4;
            case "iv4" -> VectorType.I_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void scalarForm() throws Exception {
        assertEquals(12.0f, evaluate("ldexp(1.5, 3)", Type.Float).floatReturn);
        assertEquals(0.375f, evaluate("ldexp(3.0, -3)", Type.Float).floatReturn);
        assertEquals(-2.0f, evaluate("ldexp(-2.0, 0)", Type.Float).floatReturn);
        // Overflow saturates to infinity, as GLSL scaling does.
        assertEquals(Float.POSITIVE_INFINITY,
                evaluate("ldexp(1.0, 200)", Type.Float).floatReturn);
    }

    @Test
    void vecForms() throws Exception {
        assertEquals(new Vector2f(12.0f, -1.0f),
                evaluate("ldexp(v2, iv2)", VectorType.VEC2).objectReturn);
        assertEquals(new Vector3f(1.0f, 1.0f, -4.0f),
                evaluate("ldexp(v3, iv3)", VectorType.VEC3).objectReturn);
        assertEquals(new Vector4f(0.25f, 8.0f, 0.375f, 1.0f),
                evaluate("ldexp(v4, iv4)", VectorType.VEC4).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(8.0f, evaluate("exp2(3.0)", Type.Float).floatReturn);
        assertEquals(5, evaluate("abs(-5)", Type.Int).intReturn);
        assertEquals(new Vector2f(1.5f, 2.0f),
                evaluate("abs(v2)", VectorType.VEC2).objectReturn);
    }
}
