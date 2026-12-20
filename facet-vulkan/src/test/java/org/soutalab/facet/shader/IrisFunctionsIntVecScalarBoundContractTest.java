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
 * GLSL min/max(genIType, int) and clamp(genIType, int, int) had no
 * scalar-bound forms in IrisFunctions, while the float forms
 * min(vec, float) / clamp(vec, float, float) exist (#443), so a
 * custom uniform fed by clamp(eyeBrightness, 0, 240) or
 * min(eyeBrightness, 240) over a declared ivec2 dropped as
 * unresolvable. These pins resolve and evaluate the scalar-bound
 * ivec forms over declared variables through the real parser +
 * resolver.
 */
class IrisFunctionsIntVecScalarBoundContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "eye2", new Vector2i(-5, 300),
            "eye3", new Vector3i(-5, 120, 300),
            "eye4", new Vector4i(-5, 0, 240, 300));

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

    private static Object evaluate(String source, Type resultType) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> switch (name) {
            case "eye2" -> VectorType.I_VEC2;
            case "eye3" -> VectorType.I_VEC3;
            case "eye4" -> VectorType.I_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn.objectReturn;
    }

    @Test
    void scalarBoundMinMax() throws Exception {
        assertEquals(new Vector2i(-5, 240), evaluate("min(eye2, 240)", VectorType.I_VEC2));
        assertEquals(new Vector2i(0, 300), evaluate("max(eye2, 0)", VectorType.I_VEC2));
        assertEquals(new Vector3i(-5, 120, 240), evaluate("min(eye3, 240)", VectorType.I_VEC3));
        assertEquals(new Vector4i(0, 0, 240, 300), evaluate("max(eye4, 0)", VectorType.I_VEC4));
    }

    @Test
    void scalarBoundClamp() throws Exception {
        assertEquals(new Vector2i(0, 240), evaluate("clamp(eye2, 0, 240)", VectorType.I_VEC2));
        assertEquals(new Vector3i(0, 120, 240), evaluate("clamp(eye3, 0, 240)", VectorType.I_VEC3));
        assertEquals(new Vector4i(0, 0, 240, 240), evaluate("clamp(eye4, 0, 240)", VectorType.I_VEC4));
    }

    @Test
    void neighboursUnchanged() throws Exception {
        // Same-type ivec forms and the float scalar-bound forms keep working.
        assertEquals(new Vector2i(-5, 240), evaluate("min(eye2, ivec2(240, 240))", VectorType.I_VEC2));
        assertEquals(new Vector2i(0, 240), evaluate("clamp(eye2, ivec2(0, 0), ivec2(240, 240))", VectorType.I_VEC2));
        Object clamped = evaluate("clamp(vec2(-1.0, 2.0), 0.0, 1.0)", VectorType.VEC2);
        assertEquals("( 0.000E+0  1.000E+0)", clamped.toString());
    }
}
