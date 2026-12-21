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
 * GLSL bitfieldExtract/bitfieldInsert (genIType forms) were
 * unregistered in IrisFunctions, so a custom uniform using
 * either failed to resolve and dropped. These pins resolve and
 * evaluate the scalar and ivec forms over declared ivec
 * variables through the real parser + resolver.
 */
class IrisFunctionsBitfieldContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "iv2", new Vector2i(0x1F, -16),
            "iv3", new Vector3i(0xAB, 0x10, -1),
            "iv4", new Vector4i(7, 0xF0, 0, -8),
            "jv2", new Vector2i(5, 3),
            "jv3", new Vector3i(1, 2, 3),
            "jv4", new Vector4i(9, 9, 9, 9));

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
            case "iv2", "jv2" -> VectorType.I_VEC2;
            case "iv3", "jv3" -> VectorType.I_VEC3;
            case "iv4", "jv4" -> VectorType.I_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void scalarForms() throws Exception {
        // 0xAB = 1010_1011: bits [4,8) = 1010 sign-extended = -6.
        assertEquals(-6, evaluate("bitfieldExtract(171, 4, 4)", Type.Int).intReturn);
        // Bits [0,4) = 1011 sign-extended = -5.
        assertEquals(-5, evaluate("bitfieldExtract(171, 0, 4)", Type.Int).intReturn);
        assertEquals(0, evaluate("bitfieldExtract(171, 4, 0)", Type.Int).intReturn);
        // Insert 0101 at offset 4 into 0xAB -> 0x5B.
        assertEquals(0x5B, evaluate("bitfieldInsert(171, 5, 4, 4)", Type.Int).intReturn);
        assertEquals(171, evaluate("bitfieldInsert(171, 5, 4, 0)", Type.Int).intReturn);
        // Full-width insert replaces the whole value.
        assertEquals(-1, evaluate("bitfieldInsert(0, -1, 0, 32)", Type.Int).intReturn);
    }

    @Test
    void ivecForms() throws Exception {
        assertEquals(new Vector2i(-1, 0),
                evaluate("bitfieldExtract(iv2, 0, 4)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector3i(-6, 1, -1),
                evaluate("bitfieldExtract(iv3, 4, 4)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector4i(7, 0, 0, -8),
                evaluate("bitfieldExtract(iv4, 0, 4)", VectorType.I_VEC4).objectReturn);
        assertEquals(new Vector2i(0x5F, -208),
                evaluate("bitfieldInsert(iv2, jv2, 4, 4)", VectorType.I_VEC2).objectReturn);
        assertEquals(new Vector3i(0x1B, 0x20, -193),
                evaluate("bitfieldInsert(iv3, jv3, 4, 4)", VectorType.I_VEC3).objectReturn);
        assertEquals(new Vector4i(0x97, 0x90, 0x90, -104),
                evaluate("bitfieldInsert(iv4, jv4, 4, 4)", VectorType.I_VEC4).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        assertEquals(5, evaluate("abs(-5)", Type.Int).intReturn);
        assertEquals(new Vector2i(31, 16),
                evaluate("abs(iv2)", VectorType.I_VEC2).objectReturn);
        assertEquals(1, evaluate("step(2, 3)", Type.Int).intReturn);
    }
}
