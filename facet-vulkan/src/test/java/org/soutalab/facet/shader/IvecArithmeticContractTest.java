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
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ivec arithmetic in custom uniforms (#2599): declared/input ivecs are
 * JOML-typed (I_VEC2/3/4) while the int ops were registered only for
 * the array form, so ivec + ivec, abs(ivec), min(ivec, ivec) and the
 * rest dropped as unresolvable. These tests run the production
 * parser/resolver/evaluator against the JOML target types.
 */
class IvecArithmeticContractTest {

    private static final FunctionContext NO_VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            return null;
        }

        @Override
        public boolean hasVariable(String name) {
            return false;
        }
    };

    private static Object evaluate(String source, Type target) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions, name -> null, true);
        Expression expression = resolver.resolveExpression(target, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(NO_VARIABLES, functionReturn);
        return functionReturn.objectReturn;
    }

    @Test
    void ivecOperatorsResolveAndEvaluate() throws Exception {
        assertEquals(new Vector3i(4, 6, 8),
                evaluate("ivec3(1, 2, 3) + ivec3(3, 4, 5)", VectorType.I_VEC3));
        assertEquals(new Vector3i(-2, -2, -2),
                evaluate("ivec3(1, 2, 3) - ivec3(3, 4, 5)", VectorType.I_VEC3));
        assertEquals(new Vector2i(3, 8),
                evaluate("ivec2(1, 2) * ivec2(3, 4)", VectorType.I_VEC2));
        assertEquals(new Vector2i(3, 0),
                evaluate("ivec2(7, 5) / ivec2(2, 0)", VectorType.I_VEC2));
        assertEquals(new Vector4i(1, 2, 0, 1),
                evaluate("ivec4(7, 5, 4, 1) % ivec4(3, 3, 2, 0)", VectorType.I_VEC4));
        assertEquals(new Vector2i(-1, 2),
                evaluate("-ivec2(1, -2)", VectorType.I_VEC2));
        // Nested same-op expressions keep their own operands.
        assertEquals(new Vector2i(10, 20),
                evaluate("(ivec2(1, 2) + ivec2(3, 4)) + (ivec2(6, 14) - ivec2(0, 0))",
                        VectorType.I_VEC2));
    }

    @Test
    void ivecCommonFunctionsResolveAndEvaluate() throws Exception {
        assertEquals(new Vector2i(3, 4),
                evaluate("abs(ivec2(-3, 4))", VectorType.I_VEC2));
        assertEquals(new Vector3i(1, 2, 3),
                evaluate("min(ivec3(1, 5, 3), ivec3(4, 2, 9))", VectorType.I_VEC3));
        assertEquals(new Vector3i(4, 5, 9),
                evaluate("max(ivec3(1, 5, 3), ivec3(4, 2, 9))", VectorType.I_VEC3));
        assertEquals(new Vector2i(2, 3),
                evaluate("clamp(ivec2(-1, 9), ivec2(0, 0), ivec2(2, 3))", VectorType.I_VEC2));
        assertEquals(new Vector2i(2, 0),
                evaluate("mod(ivec2(-1, 5), ivec2(3, 0))", VectorType.I_VEC2));
        assertEquals(new Vector2i(2, 1),
                evaluate("fmod(ivec2(-1, 7), ivec2(3, 3))", VectorType.I_VEC2));
        assertEquals(new Vector2i(0, 1),
                evaluate("step(ivec2(2, 2), ivec2(1, 2))", VectorType.I_VEC2));
    }
}
