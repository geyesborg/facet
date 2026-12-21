package org.soutalab.facet.shader;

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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * GLSL logical xor in custom uniform expressions. {@code ^^} and
 * {@code xor(bvec, bvec)} were absent while {@code &&}, {@code ||},
 * {@code not}, {@code any} and {@code all} were registered, so a
 * uniform written {@code a ^^ b} or {@code xor(flagsA, flagsB)}
 * failed to parse/resolve and the whole uniform was dropped. These
 * pins resolve and evaluate both forms through the real parser +
 * resolver over declared bool/bvec variables, including GLSL
 * precedence ({@code &&} tighter than {@code ^^} tighter than
 * {@code ||}) and the logical neighbours.
 */
class IrisFunctionsLogicalXorContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        if (value instanceof Boolean b) {
            holder.booleanReturn = b;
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

    private static boolean evalBool(String source) throws Exception {
        return evaluate(Type.Boolean, source, Map.of()).booleanReturn;
    }

    @Test
    void scalarLogicalXorOperator() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "isRaining", constant(Type.Boolean, true),
                "isSnowing", constant(Type.Boolean, false));
        assertEquals(true, evaluate(Type.Boolean,
                "isRaining ^^ isSnowing", variables).booleanReturn);
        assertEquals(false, evalBool("true ^^ true"));
        assertEquals(false, evalBool("false ^^ false"));
        assertEquals(true, evalBool("false ^^ true"));
        // Chained xor is associative: (true ^^ true) ^^ true.
        assertEquals(true, evalBool("true ^^ true ^^ true"));
    }

    @Test
    void bvecXorFunction() throws Exception {
        Map<String, ConstantExpression> variables = Map.of(
                "flagsA", constant(VectorType.B_VEC3, new boolean[]{true, false, true}),
                "flagsB", constant(VectorType.B_VEC3, new boolean[]{true, true, false}));
        boolean[] result = (boolean[]) evaluate(VectorType.B_VEC3,
                "xor(flagsA, flagsB)", variables).objectReturn;
        assertArrayEquals(new boolean[]{false, true, true}, result);
        // The result feeds the existing reductions.
        assertEquals(true, evaluate(Type.Boolean,
                "any(xor(flagsA, flagsB))", variables).booleanReturn);
        assertEquals(false, evaluate(Type.Boolean,
                "all(xor(flagsA, flagsB))", variables).booleanReturn);
    }

    @Test
    void glslPrecedence() throws Exception {
        // && binds tighter than ^^: true ^^ (true && false).
        assertEquals(true, evalBool("true ^^ true && false"));
        // ^^ binds tighter than ||: true || (true ^^ true).
        assertEquals(true, evalBool("true || true ^^ true"));
        // Equality binds tighter than ^^, as it does than &&.
        assertEquals(true, evalBool("1 == 1 ^^ false"));
    }

    @Test
    void logicalNeighboursUnchanged() throws Exception {
        assertEquals(false, evalBool("true && false"));
        assertEquals(true, evalBool("true || false"));
        assertEquals(false, evalBool("!true"));
        assertEquals(true, evalBool("not(false)"));
        assertEquals(true, evalBool("true && false || true"));
    }

    @Test
    void nonBoolOperandsRefuse() {
        assertThrows(Exception.class, () -> evalBool("1 ^^ 2"));
        assertThrows(Exception.class, () -> evalBool("1.0 ^^ 2.0"));
        assertThrows(Exception.class, () -> evalBool("xor(1, 2)"));
        assertThrows(Exception.class, () -> evalBool("true ^^ 1"));
    }
}
