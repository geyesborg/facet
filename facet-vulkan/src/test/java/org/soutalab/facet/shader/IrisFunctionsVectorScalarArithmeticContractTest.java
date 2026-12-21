package org.soutalab.facet.shader;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector3i;
import org.joml.Vector4f;
import org.joml.Vector4i;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.VectorType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.ConstantExpression;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL vector-scalar arithmetic in custom uniform expressions:
 * vec2/3/4 op float and float op vec2/3/4 for + - * /, and
 * ivec2/3/4 op int and int op ivec2/3/4 for + - * / %. Only the
 * same-type vec-vec and scalar forms were registered (the
 * vec-scalar helpers only served min/max/mod), so a custom
 * uniform written f3 * 2.0 or 2 * i3 failed to resolve and the
 * whole uniform was dropped. The scalar applies component-wise
 * in operand order, and integer division/remainder by zero keep
 * the guarded 0 result the ivec-ivec forms use. Mismatched
 * vector sizes stay unregistered and fail closed, matching GLSL.
 */
class IrisFunctionsVectorScalarArithmeticContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        return type.createConstant(holder);
    }

    private static FunctionReturn evaluate(Type targetType, String source,
                                           Map<String, ConstantExpression> variables) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = variables.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(targetType, element);
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                return variables.get(name);
            }

            @Override
            public boolean hasVariable(String name) {
                return variables.containsKey(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn;
    }

    private static Map<String, ConstantExpression> vars() {
        return Map.of(
                "f2", constant(VectorType.VEC2, new Vector2f(1.0f, 2.0f)),
                "f3", constant(VectorType.VEC3, new Vector3f(1.0f, 2.0f, 4.0f)),
                "f4", constant(VectorType.VEC4, new Vector4f(1.0f, 2.0f, 4.0f, 8.0f)),
                "i3", constant(VectorType.I_VEC3, new Vector3i(6, 10, 15)),
                "i4", constant(VectorType.I_VEC4, new Vector4i(6, 10, 15, 20)));
    }

    @Test
    void floatVectorScalarResolves() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        Vector3f scaled = (Vector3f) evaluate(VectorType.VEC3, "f3 * 2.0", variables).objectReturn;
        assertEquals(2.0f, scaled.x, 1e-6f);
        assertEquals(4.0f, scaled.y, 1e-6f);
        assertEquals(8.0f, scaled.z, 1e-6f);

        Vector3f added = (Vector3f) evaluate(VectorType.VEC3, "f3 + 1.0", variables).objectReturn;
        assertEquals(2.0f, added.x, 1e-6f);
        assertEquals(3.0f, added.y, 1e-6f);
        assertEquals(5.0f, added.z, 1e-6f);

        Vector3f subtracted = (Vector3f) evaluate(VectorType.VEC3, "f3 - 1.0", variables).objectReturn;
        assertEquals(0.0f, subtracted.x, 1e-6f);
        assertEquals(1.0f, subtracted.y, 1e-6f);
        assertEquals(3.0f, subtracted.z, 1e-6f);

        Vector4f divided = (Vector4f) evaluate(VectorType.VEC4, "f4 / 2.0", variables).objectReturn;
        assertEquals(0.5f, divided.x, 1e-6f);
        assertEquals(1.0f, divided.y, 1e-6f);
        assertEquals(2.0f, divided.z, 1e-6f);
        assertEquals(4.0f, divided.w, 1e-6f);
    }

    @Test
    void floatScalarVectorResolvesInOperandOrder() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        Vector3f scaled = (Vector3f) evaluate(VectorType.VEC3, "2.0 * f3", variables).objectReturn;
        assertEquals(2.0f, scaled.x, 1e-6f);
        assertEquals(4.0f, scaled.y, 1e-6f);
        assertEquals(8.0f, scaled.z, 1e-6f);

        // Operand order matters: 8.0 - f3 is not f3 - 8.0.
        Vector3f subtracted = (Vector3f) evaluate(VectorType.VEC3, "8.0 - f3", variables).objectReturn;
        assertEquals(7.0f, subtracted.x, 1e-6f);
        assertEquals(6.0f, subtracted.y, 1e-6f);
        assertEquals(4.0f, subtracted.z, 1e-6f);

        Vector3f divided = (Vector3f) evaluate(VectorType.VEC3, "8.0 / f3", variables).objectReturn;
        assertEquals(8.0f, divided.x, 1e-6f);
        assertEquals(4.0f, divided.y, 1e-6f);
        assertEquals(2.0f, divided.z, 1e-6f);

        Vector2f added = (Vector2f) evaluate(VectorType.VEC2, "1.0 + f2", variables).objectReturn;
        assertEquals(2.0f, added.x, 1e-6f);
        assertEquals(3.0f, added.y, 1e-6f);
    }

    @Test
    void intVectorScalarResolves() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        Vector3i scaled = (Vector3i) evaluate(VectorType.I_VEC3, "i3 * 2", variables).objectReturn;
        assertEquals(12, scaled.x);
        assertEquals(20, scaled.y);
        assertEquals(30, scaled.z);

        Vector3i added = (Vector3i) evaluate(VectorType.I_VEC3, "i3 + 1", variables).objectReturn;
        assertEquals(7, added.x);
        assertEquals(11, added.y);
        assertEquals(16, added.z);

        // Integer division truncates, as the ivec-ivec form does.
        Vector3i divided = (Vector3i) evaluate(VectorType.I_VEC3, "i3 / 4", variables).objectReturn;
        assertEquals(1, divided.x);
        assertEquals(2, divided.y);
        assertEquals(3, divided.z);

        Vector3i remainder = (Vector3i) evaluate(VectorType.I_VEC3, "i3 % 4", variables).objectReturn;
        assertEquals(2, remainder.x);
        assertEquals(2, remainder.y);
        assertEquals(3, remainder.z);

        // Zero divisor keeps the guarded 0, never throws.
        Vector3i byZero = (Vector3i) evaluate(VectorType.I_VEC3, "i3 / 0", variables).objectReturn;
        assertEquals(0, byZero.x);
        assertEquals(0, byZero.y);
        assertEquals(0, byZero.z);
        Vector3i remainderByZero = (Vector3i) evaluate(VectorType.I_VEC3, "i3 % 0", variables).objectReturn;
        assertEquals(0, remainderByZero.x);
        assertEquals(0, remainderByZero.y);
        assertEquals(0, remainderByZero.z);
    }

    @Test
    void intScalarVectorResolvesInOperandOrder() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        Vector3i scaled = (Vector3i) evaluate(VectorType.I_VEC3, "2 * i3", variables).objectReturn;
        assertEquals(12, scaled.x);
        assertEquals(20, scaled.y);
        assertEquals(30, scaled.z);

        Vector3i subtracted = (Vector3i) evaluate(VectorType.I_VEC3, "20 - i3", variables).objectReturn;
        assertEquals(14, subtracted.x);
        assertEquals(10, subtracted.y);
        assertEquals(5, subtracted.z);

        Vector3i divided = (Vector3i) evaluate(VectorType.I_VEC3, "60 / i3", variables).objectReturn;
        assertEquals(10, divided.x);
        assertEquals(6, divided.y);
        assertEquals(4, divided.z);

        Vector4i remainder = (Vector4i) evaluate(VectorType.I_VEC4, "32 % i4", variables).objectReturn;
        assertEquals(2, remainder.x);
        assertEquals(2, remainder.y);
        assertEquals(2, remainder.z);
        assertEquals(12, remainder.w);
    }

    @Test
    void neighboursStillResolveAndMismatchedSizesRefuse() throws Exception {
        Map<String, ConstantExpression> variables = vars();
        // Same-type vec-vec and the existing vec-scalar min neighbour.
        Vector3f sum = (Vector3f) evaluate(VectorType.VEC3, "f3 + f3", variables).objectReturn;
        assertEquals(2.0f, sum.x, 1e-6f);
        assertEquals(8.0f, sum.z, 1e-6f);
        Vector3f clamped = (Vector3f) evaluate(VectorType.VEC3, "min(f3, 2.0)", variables).objectReturn;
        assertEquals(1.0f, clamped.x, 1e-6f);
        assertEquals(2.0f, clamped.z, 1e-6f);
        Vector3i intSum = (Vector3i) evaluate(VectorType.I_VEC3, "i3 + i3", variables).objectReturn;
        assertEquals(12, intSum.x);
        assertEquals(30, intSum.z);

        // Mismatched vector sizes are not GLSL and stay refused.
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "f2 + f3", variables));
        assertThrows(Exception.class,
                () -> evaluate(VectorType.VEC3, "f3 * f2", variables));
    }
}
