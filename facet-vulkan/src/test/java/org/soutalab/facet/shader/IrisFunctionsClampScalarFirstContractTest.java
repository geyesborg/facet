package org.soutalab.facet.shader;

import org.joml.Vector3f;
import org.joml.Vector3i;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.expression.VariableExpression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Clamp broadcast mirrors were registered vec-first only, so the
 * scalar-first shapes clamp(0.5, loVec, hiVec), clamp(0.5, 0.0, hiVec),
 * clamp(0.5, loVec, 1.0) and their int/ivec mirrors failed to resolve and
 * dropped the custom uniform, unlike the mix/fma/smoothstep broadcast
 * families. The scalar value now broadcasts against per-component bounds.
 */
class IrisFunctionsClampScalarFirstContractTest {

    private static final FunctionContext VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            Object value = switch (name) {
                case "lo" -> new Vector3f(0.0f, 1.0f, 2.0f);
                case "hi" -> new Vector3f(1.0f, 2.0f, 3.0f);
                case "ilo" -> new Vector3i(0, 1, 2);
                case "ihi" -> new Vector3i(1, 2, 3);
                default -> null;
            };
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
            return getVariable(name) != null;
        }
    };

    private static Type variableType(String name) {
        return switch (name) {
            case "lo", "hi" -> VectorType.VEC3;
            case "ilo", "ihi" -> VectorType.I_VEC3;
            default -> null;
        };
    }

    private static Object evaluate(Type targetType, String source) throws Exception {
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions, IrisFunctionsClampScalarFirstContractTest::variableType, true);
        Expression expression = resolver.resolveExpression(
                targetType, Parser.parse(source, IrisOptions.options));
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(VARIABLES, functionReturn);
        return functionReturn.objectReturn;
    }

    @Test
    void scalarValueAgainstVecBoundsResolves() throws Exception {
        assertEquals(new Vector3f(0.5f, 1.0f, 2.0f),
                evaluate(VectorType.VEC3, "clamp(0.5, lo, hi)"));
        assertEquals(new Vector3f(0.5f, 0.5f, 0.5f),
                evaluate(VectorType.VEC3, "clamp(0.5, 0.0, hi)"));
        assertEquals(new Vector3f(0.5f, 1.0f, 2.0f),
                evaluate(VectorType.VEC3, "clamp(0.5, lo, 3.0)"));
    }

    @Test
    void scalarValueAgainstIvecBoundsResolves() throws Exception {
        assertEquals(new Vector3i(1, 1, 2),
                evaluate(VectorType.I_VEC3, "clamp(1, ilo, ihi)"));
        assertEquals(new Vector3i(1, 1, 1),
                evaluate(VectorType.I_VEC3, "clamp(1, 0, ihi)"));
        assertEquals(new Vector3i(1, 1, 2),
                evaluate(VectorType.I_VEC3, "clamp(1, ilo, 3)"));
    }

    @Test
    void vecFirstNeighboursStillResolve() throws Exception {
        assertEquals(new Vector3f(1.0f, 2.0f, 3.0f),
                evaluate(VectorType.VEC3, "clamp(hi, 0.0, 3.0)"));
        assertEquals(new Vector3i(1, 2, 3),
                evaluate(VectorType.I_VEC3, "clamp(ihi, ilo, 3)"));
    }

    @Test
    void mismatchedSizesStayRefused() {
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.VEC3, "clamp(0.5, vec2(0.0), hi)"));
        assertThrows(RuntimeException.class,
                () -> evaluate(VectorType.I_VEC3, "clamp(1, ivec2(0), ihi)"));
    }
}
