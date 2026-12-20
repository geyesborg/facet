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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL equal/notEqual had only float-vec forms in IrisFunctions,
 * while the ==/!= operator names (equals/notEquals) also have
 * ivec2/3/4 and bool-returning bvec2/3/4 forms, so a bool custom
 * uniform fed by equal(eyeBrightness, ivec2(0, 240)) or
 * notEqual(flagsA, flagsB) over declared bvecs dropped as
 * unresolvable. These pins resolve and evaluate the ivec and bvec
 * forms over declared variables through the real parser + resolver,
 * in the same all-equal / any-differ bool form as the existing
 * float-vec forms (#2578).
 */
class IrisFunctionsEqualNotEqualContractTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "eye2", new Vector2i(0, 240),
            "eye3", new Vector3i(1, 2, 3),
            "eye4", new Vector4i(1, 2, 3, 4),
            "flags2", new boolean[]{true, false},
            "flags3", new boolean[]{true, true, false},
            "flags4", new boolean[]{true, true, true, true});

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
                    functionReturn.objectReturn = value instanceof boolean[] flags ? flags.clone() : value;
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

    private static boolean evaluate(String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> switch (name) {
            case "eye2" -> VectorType.I_VEC2;
            case "eye3" -> VectorType.I_VEC3;
            case "eye4" -> VectorType.I_VEC4;
            case "flags2" -> VectorType.B_VEC2;
            case "flags3" -> VectorType.B_VEC3;
            case "flags4" -> VectorType.B_VEC4;
            default -> null;
        }, true);
        Expression expression = resolver.resolveExpression(Type.Boolean, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(CONTEXT, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void ivecForms() throws Exception {
        assertTrue(evaluate("equal(eye2, ivec2(0, 240))"));
        assertFalse(evaluate("equal(eye2, ivec2(0, 239))"));
        assertTrue(evaluate("equal(eye3, ivec3(1, 2, 3))"));
        assertFalse(evaluate("equal(eye4, ivec4(1, 2, 3, 5))"));
        assertFalse(evaluate("notEqual(eye2, ivec2(0, 240))"));
        // Any component differs, not all (#2578).
        assertTrue(evaluate("notEqual(eye3, ivec3(1, 2, 4))"));
        assertTrue(evaluate("notEqual(eye4, ivec4(1, 2, 3, 5))"));
    }

    @Test
    void bvecForms() throws Exception {
        assertTrue(evaluate("equal(flags2, flags2)"));
        assertFalse(evaluate("equal(flags3, not(flags3))"));
        assertTrue(evaluate("equal(flags4, flags4)"));
        assertFalse(evaluate("notEqual(flags2, flags2)"));
        assertTrue(evaluate("notEqual(flags3, not(flags3))"));
    }

    @Test
    void neighboursUnchanged() throws Exception {
        // Float-vec forms and the ==/!= operator names keep working.
        assertTrue(evaluate("equal(vec3(1.0, 2.0, 3.0), vec3(1.0, 2.0, 3.0))"));
        assertTrue(evaluate("notEqual(vec2(1.0, 2.0), vec2(1.0, 3.0))"));
        assertTrue(evaluate("eye2 == ivec2(0, 240)"));
        assertTrue(evaluate("eye3 != ivec3(1, 2, 4)"));
    }
}
