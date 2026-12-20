package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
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
 * GLSL mix(genType, genType, bool/genBType) had no bool/bvec-selector
 * forms in IrisFunctions, only the float-selector forms, so a custom
 * uniform fed by mix(a, b, flag) or mix(vec3, vec3, bvec3) failed to
 * resolve and dropped. These pins resolve and evaluate the
 * bool-selector forms over declared bvec variables through the real
 * parser + resolver.
 */
class IrisFunctionsMixBoolSelectorContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "flag", Boolean.TRUE,
            "sel2", new boolean[]{true, false},
            "sel3", new boolean[]{false, true, false},
            "sel4", new boolean[]{true, false, true, false});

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
                    if (value instanceof Boolean b) {
                        functionReturn.booleanReturn = b;
                    } else {
                        functionReturn.objectReturn = value;
                    }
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
            case "flag" -> Type.Boolean;
            case "sel2" -> VectorType.B_VEC2;
            case "sel3" -> VectorType.B_VEC3;
            case "sel4" -> VectorType.B_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(resultType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn;
    }

    @Test
    void scalarBoolSelector() throws Exception {
        assertEquals(2.0f, evaluate("mix(1.0, 2.0, flag)", Type.Float).floatReturn);
        assertEquals(1.0f, evaluate("mix(1.0, 2.0, !flag)", Type.Float).floatReturn);
    }

    @Test
    void vecBvecSelector() throws Exception {
        assertEquals(new Vector2f(10.0f, 2.0f),
                evaluate("mix(vec2(1.0, 2.0), vec2(10.0, 20.0), sel2)", VectorType.VEC2).objectReturn);
        assertEquals(new Vector3f(1.0f, 20.0f, 3.0f),
                evaluate("mix(vec3(1.0, 2.0, 3.0), vec3(10.0, 20.0, 30.0), sel3)", VectorType.VEC3).objectReturn);
        assertEquals(new Vector4f(10.0f, 2.0f, 30.0f, 4.0f),
                evaluate("mix(vec4(1.0, 2.0, 3.0, 4.0), vec4(10.0, 20.0, 30.0, 40.0), sel4)", VectorType.VEC4).objectReturn);
    }

    @Test
    void neighboursUnchanged() throws Exception {
        // Float-selector mix forms keep working.
        assertEquals(1.5f, evaluate("mix(1.0, 2.0, 0.5)", Type.Float).floatReturn);
        assertEquals(new Vector2f(1.5f, 11.0f),
                evaluate("mix(vec2(1.0, 2.0), vec2(2.0, 20.0), 0.5)", VectorType.VEC2).objectReturn);
        assertEquals(new Vector2f(1.0f, 20.0f),
                evaluate("mix(vec2(1.0, 2.0), vec2(2.0, 20.0), vec2(0.0, 1.0))", VectorType.VEC2).objectReturn);
    }
}
