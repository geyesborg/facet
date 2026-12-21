package org.soutalab.facet.shader;

import org.joml.Vector3i;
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
 * GLSL bitwise and shift operators in custom uniform expressions.
 * {@code & | ^ << >>} and unary {@code ~} were absent from IrisOptions
 * and IrisFunctions, so a uniform written {@code flags & 4},
 * {@code biomeId >> 2} or {@code ~mask} failed to parse and the whole
 * uniform was dropped. These pins resolve and evaluate each operator
 * through the real parser + resolver over declared int/ivec variables,
 * including GLSL precedence and the neighbours that share a first
 * character ({@code <}, {@code <=}, {@code &&}, {@code ||}).
 */
class IrisFunctionsBitwiseOperatorsContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        if (value instanceof Integer i) {
            holder.intReturn = i;
        }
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

    private static int evalInt(String source) throws Exception {
        return evaluate(Type.Int, source, Map.of()).intReturn;
    }

    @Test
    void scalarBitwiseAndShift() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "flags", constant(Type.Int, 12));
        assertEquals(4, evaluate(Type.Int, "flags & 6", variables).intReturn);
        assertEquals(14, evalInt("12 | 6"));
        assertEquals(10, evalInt("12 ^ 6"));
        assertEquals(48, evalInt("12 << 2"));
        assertEquals(3, evalInt("12 >> 2"));
        // Arithmetic right shift keeps the sign, as in GLSL for int.
        assertEquals(-4, evalInt("-16 >> 2"));
        assertEquals(-13, evalInt("~12"));
        assertEquals(12, evalInt("~~12"));
    }

    @Test
    void ivecAndScalarMixedForms() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "eyeBrightness", constant(VectorType.I_VEC3, new Vector3i(12, 10, 7)));
        Vector3i and = (Vector3i) evaluate(VectorType.I_VEC3,
                "eyeBrightness & ivec3(10, 12, 3)", variables).objectReturn;
        assertEquals(8, and.x);
        assertEquals(8, and.y);
        assertEquals(3, and.z);

        Vector3i shifted = (Vector3i) evaluate(VectorType.I_VEC3,
                "eyeBrightness >> 1", variables).objectReturn;
        assertEquals(6, shifted.x);
        assertEquals(5, shifted.y);
        assertEquals(3, shifted.z);

        Vector3i scalarFirst = (Vector3i) evaluate(VectorType.I_VEC3,
                "1 << eyeBrightness", variables).objectReturn;
        assertEquals(4096, scalarFirst.x);
        assertEquals(1024, scalarFirst.y);
        assertEquals(128, scalarFirst.z);

        Vector3i inverted = (Vector3i) evaluate(VectorType.I_VEC3,
                "~eyeBrightness", variables).objectReturn;
        assertEquals(-13, inverted.x);
        assertEquals(-11, inverted.y);
        assertEquals(-8, inverted.z);
    }

    @Test
    void glslPrecedence() throws Exception {
        // Shift binds looser than additive: 1 << (2 + 1).
        assertEquals(8, evalInt("1 << 2 + 1"));
        // Equality binds tighter than &: (1 == 1) & ... is a type error
        // in GLSL, so use the int form: & looser than == means
        // 1 & 3 == 1 parses as 1 & (3 == 1) and must refuse, while
        // (1 & 3) == 1 is true.
        assertEquals(true, evaluate(Type.Boolean, "(1 & 3) == 1", Map.of()).booleanReturn);
        assertThrows(Exception.class, () -> evaluate(Type.Boolean, "1 & 3 == 1", Map.of()));
        // & tighter than ^ tighter than |: 1 | 2 ^ 3 & 1 == 1 | (2 ^ (3 & 1)).
        assertEquals(1 | (2 ^ (3 & 1)), evalInt("1 | 2 ^ 3 & 1"));
        // Relational tighter than equality, unchanged neighbour.
        assertEquals(true, evaluate(Type.Boolean, "true == 1 < 2", Map.of()).booleanReturn);
    }

    @Test
    void neighboursSharingFirstCharacter() throws Exception {
        assertEquals(true, evaluate(Type.Boolean, "1 < 2", Map.of()).booleanReturn);
        assertEquals(true, evaluate(Type.Boolean, "2 <= 2", Map.of()).booleanReturn);
        assertEquals(false, evaluate(Type.Boolean, "2 > 2", Map.of()).booleanReturn);
        assertEquals(true, evaluate(Type.Boolean, "2 >= 2", Map.of()).booleanReturn);
        assertEquals(true, evaluate(Type.Boolean, "true && false || true", Map.of()).booleanReturn);
        assertEquals(false, evaluate(Type.Boolean, "!true", Map.of()).booleanReturn);
        assertEquals(3, evalInt("1 + 2"));
    }

    @Test
    void floatOperandsRefuse() {
        assertThrows(Exception.class, () -> evaluate(Type.Int, "1.0 & 2.0", Map.of()));
        assertThrows(Exception.class, () -> evaluate(Type.Int, "1.0 << 2", Map.of()));
        assertThrows(Exception.class, () -> evaluate(Type.Int, "~1.0", Map.of()));
        assertThrows(Exception.class, () -> evaluate(Type.Boolean, "true & false", Map.of()));
    }
}
