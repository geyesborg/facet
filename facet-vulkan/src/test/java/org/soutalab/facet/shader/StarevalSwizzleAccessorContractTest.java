package org.soutalab.facet.shader;

import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector2i;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.MatrixType;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Accessors were only readable after a bare identifier or another access:
 * `(a + b).x`, `vec3(...).xy`, `if(...).xyz` all failed to tokenize, and
 * multi-component swizzles like `sunPosition.xyz` had no registered
 * function even after an identifier. These pins drive the real parser +
 * resolver: the base of `.` may now be any value expression (composite
 * elements implement AccessibleExpressionElement), and swizzle accessors
 * of length 2-4 resolve when every component comes from the same set
 * (xyzw, rgba, stpq, or the digit aliases) and is in bounds. Mixed sets,
 * out-of-bounds components, length-5 strings, and scalar literal bases
 * keep failing closed.
 */
class StarevalSwizzleAccessorContractTest {

    private static final FunctionContext VARIABLES = new FunctionContext() {
        @Override
        public Expression getVariable(String name) {
            Object value = switch (name) {
                case "sunPosition" -> new Vector3f(7.0f, 8.0f, 9.0f);
                case "iPos" -> new Vector3i(2, 4, 8);
                case "gbufferModelView" -> new Matrix4f().scale(2.0f, 3.0f, 4.0f);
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
            case "sunPosition" -> VectorType.VEC3;
            case "iPos" -> VectorType.I_VEC3;
            case "gbufferModelView" -> MatrixType.MAT4;
            default -> null;
        };
    }

    private static FunctionReturn evaluate(Type targetType, String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(
                IrisFunctions.functions, StarevalSwizzleAccessorContractTest::variableType, true);
        Expression expression = resolver.resolveExpression(targetType, element);
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(VARIABLES, functionReturn);
        return functionReturn;
    }

    @Test
    void accessorAfterParenthesisedExpression() throws Exception {
        Vector2f xy = (Vector2f) evaluate(VectorType.VEC2,
                "(sunPosition + sunPosition).xy").objectReturn;
        assertEquals(14.0f, xy.x, 1e-6f);
        assertEquals(16.0f, xy.y, 1e-6f);
    }

    @Test
    void accessorAfterFunctionCall() throws Exception {
        Vector2f xy = (Vector2f) evaluate(VectorType.VEC2,
                "vec3(1.0, 2.0, 3.0).xy").objectReturn;
        assertEquals(1.0f, xy.x, 1e-6f);
        assertEquals(2.0f, xy.y, 1e-6f);

        Vector2f picked = (Vector2f) evaluate(VectorType.VEC2,
                "if(1.0 < 2.0, sunPosition, vec3(0.0, 0.0, 0.0)).yz").objectReturn;
        assertEquals(8.0f, picked.x, 1e-6f);
        assertEquals(9.0f, picked.y, 1e-6f);
    }

    @Test
    void multiComponentSwizzleOnIdentifier() throws Exception {
        Vector3f xyz = (Vector3f) evaluate(VectorType.VEC3, "sunPosition.xyz").objectReturn;
        assertEquals(7.0f, xyz.x, 1e-6f);
        assertEquals(8.0f, xyz.y, 1e-6f);
        assertEquals(9.0f, xyz.z, 1e-6f);

        Vector2f zy = (Vector2f) evaluate(VectorType.VEC2, "sunPosition.zy").objectReturn;
        assertEquals(9.0f, zy.x, 1e-6f);
        assertEquals(8.0f, zy.y, 1e-6f);

        Vector4f wzyx = (Vector4f) evaluate(VectorType.VEC4,
                "vec4(1.0, 2.0, 3.0, 4.0).wzyx").objectReturn;
        assertEquals(4.0f, wzyx.x, 1e-6f);
        assertEquals(3.0f, wzyx.y, 1e-6f);
        assertEquals(2.0f, wzyx.z, 1e-6f);
        assertEquals(1.0f, wzyx.w, 1e-6f);

        // Repeated components are valid, as in GLSL.
        Vector2f xx = (Vector2f) evaluate(VectorType.VEC2, "sunPosition.xx").objectReturn;
        assertEquals(7.0f, xx.x, 1e-6f);
        assertEquals(7.0f, xx.y, 1e-6f);
    }

    @Test
    void swizzlesFromOtherComponentSets() throws Exception {
        Vector3f rgb = (Vector3f) evaluate(VectorType.VEC3, "sunPosition.rgb").objectReturn;
        assertEquals(7.0f, rgb.x, 1e-6f);
        assertEquals(8.0f, rgb.y, 1e-6f);
        assertEquals(9.0f, rgb.z, 1e-6f);

        Vector2f st = (Vector2f) evaluate(VectorType.VEC2, "sunPosition.st").objectReturn;
        assertEquals(7.0f, st.x, 1e-6f);
        assertEquals(8.0f, st.y, 1e-6f);

        // The digit aliases form their own set: .21 = .zy.
        Vector2f digits = (Vector2f) evaluate(VectorType.VEC2, "sunPosition.21").objectReturn;
        assertEquals(9.0f, digits.x, 1e-6f);
        assertEquals(8.0f, digits.y, 1e-6f);
    }

    @Test
    void intVectorSwizzle() throws Exception {
        Vector2i zy = (Vector2i) evaluate(VectorType.I_VEC2, "iPos.zy").objectReturn;
        assertEquals(8, zy.x);
        assertEquals(4, zy.y);
    }

    @Test
    void chainedAccessAcrossWidenedBase() throws Exception {
        Vector2f xy = (Vector2f) evaluate(VectorType.VEC2,
                "sunPosition.xyz.xy").objectReturn;
        assertEquals(7.0f, xy.x, 1e-6f);
        assertEquals(8.0f, xy.y, 1e-6f);

        float z = evaluate(Type.Float, "(sunPosition + sunPosition).xyz.z").floatReturn;
        assertEquals(18.0f, z, 1e-6f);
    }

    @Test
    void singleComponentAndMatrixAccessUnchanged() throws Exception {
        assertEquals(9.0f, evaluate(Type.Float, "sunPosition.z").floatReturn, 1e-6f);
        assertEquals(8.0f, evaluate(Type.Float, "sunPosition.g").floatReturn, 1e-6f);

        // Matrix column access keeps returning the column vector.
        Vector4f column = (Vector4f) evaluate(VectorType.VEC4, "gbufferModelView.z").objectReturn;
        assertEquals(0.0f, column.x, 1e-6f);
        assertEquals(0.0f, column.y, 1e-6f);
        assertEquals(4.0f, column.z, 1e-6f);
        assertEquals(0.0f, column.w, 1e-6f);
    }

    @Test
    void invalidSwizzlesFailClosed() {
        // Mixed component sets register no function: resolution drops the
        // expression, which CustomUniforms turns into a dropped variable.
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC2, "sunPosition.xr"));

        // Out of bounds for the base vector.
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC2, "sunPosition.wx"));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC4, "sunPosition.xyzw"));
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC2,
                "vec2(1.0, 2.0).yz"));

        // Longer than four components.
        assertThrows(Exception.class, () -> evaluate(VectorType.VEC4, "sunPosition.xyzxx"));
    }

    @Test
    void scalarLiteralStillCannotTakeAnAccessor() {
        assertThrows(Exception.class, () -> evaluate(Type.Float, "(5.0).x"));
    }
}
