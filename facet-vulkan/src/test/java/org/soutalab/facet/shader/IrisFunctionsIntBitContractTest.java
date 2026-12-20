package org.soutalab.facet.shader;

import org.joml.Vector2i;
import org.joml.Vector3i;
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
 * GLSL integer bit functions bitCount/findLSB/findMSB/
 * bitfieldReverse (genIType) were unregistered in IrisFunctions,
 * so a custom uniform using them failed to resolve and dropped.
 * These pins resolve and evaluate the scalar and ivec forms over
 * declared ivec variables through the real parser + resolver.
 */
class IrisFunctionsIntBitContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "iv2", new Vector2i(0b1011, 0),
            "iv3", new Vector3i(8, -8, -1),
            "iv4", new Vector4i(1, 2, 3, 4));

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
            case "iv2" -> VectorType.I_VEC2;
            case "iv3" -> VectorType.I_VEC3;
            case "iv4" -> VectorType.I_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void scalarForms() throws Exception {
        assertEquals(3, evaluate("bitCount(11)", Type.Int).intReturn);
        assertEquals(0, evaluate("findLSB(11)", Type.Int).intReturn);
        assertEquals(-1, evaluate("findLSB(0)", Type.Int).intReturn);
        assertEquals(3, evaluate("findMSB(11)", Type.Int).intReturn);
        assertEquals(-1, evaluate("findMSB(0)", Type.Int).intReturn);
        assertEquals(-1, evaluate("findMSB(-1)", Type.Int).intReturn);
        // -8 = ...11111000: most significant 0 bit is at position 2.
        assertEquals(2, evaluate("findMSB(-8)", Type.Int).intReturn);
        assertEquals(Integer.reverse(11), evaluate("bitfieldReverse(11)", Type.Int).intReturn);
    }

    @Test
    void ivecForms() throws Exception {
        assertEquals(new Vector2i(3, 0),
                evaluate("bitCount(iv2)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector3i(3, 3, 0),
                evaluate("findLSB(iv3)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector3i(3, 2, -1),
                evaluate("findMSB(iv3)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector4i(Integer.reverse(1), Integer.reverse(2),
                        Integer.reverse(3), Integer.reverse(4)),
                evaluate("bitfieldReverse(iv4)", VectorType.I_VEC4).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(5, evaluate("abs(-5)", Type.Int).intReturn);
        assertEquals(new Vector2i(11, 0),
                evaluate("abs(iv2)", VectorType.I_VEC2).objectReturn);
    }
}
