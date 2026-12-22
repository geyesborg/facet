package org.soutalab.facet.shader;

import org.joml.Matrix2f;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisFunctions;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.parsing.MatrixType;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;
import org.soutalab.facet.shader.stareval.expression.ConstantExpression;
import org.soutalab.facet.shader.stareval.expression.Expression;
import org.soutalab.facet.shader.stareval.function.FunctionContext;
import org.soutalab.facet.shader.stareval.function.FunctionReturn;
import org.soutalab.facet.shader.stareval.function.Type;
import org.soutalab.facet.shader.stareval.parser.Parser;
import org.soutalab.facet.shader.stareval.resolver.ExpressionResolver;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GLSL matrix equality (matN == matN, matN != matN) returns a bool,
 * true only when every component matches. Matrix arithmetic was
 * registered but equality was not, so a bool custom uniform written
 * gbufferModelView == mat4(1.0) dropped while vec/ivec/bvec equality
 * resolves. These pins resolve and evaluate the operators through
 * the real parser + resolver over declared variables; mismatched
 * sizes stay refused.
 */
class IrisFunctionsMatrixEqualityContractTest {

    private static ConstantExpression constant(Type type, Object value) {
        FunctionReturn holder = new FunctionReturn();
        holder.objectReturn = value;
        return type.createConstant(holder);
    }

    private static final Map<String, ConstantExpression> VARIABLES = Map.of(
            "m2", constant(MatrixType.MAT2, new Matrix2f()),
            "m3", constant(MatrixType.MAT3, new Matrix3f()),
            "m4", constant(MatrixType.MAT4, new Matrix4f()),
            "scaled4", constant(MatrixType.MAT4, new Matrix4f().scale(2.0f)));

    private static boolean evaluate(String source) throws Exception {
        ExpressionElement element = Parser.parse(source, IrisOptions.options);
        ExpressionResolver resolver = new ExpressionResolver(IrisFunctions.functions,
                name -> {
                    ConstantExpression variable = VARIABLES.get(name);
                    return variable == null ? null : variable.getType();
                }, true);
        Expression expression = resolver.resolveExpression(Type.Boolean, element);
        FunctionContext context = new FunctionContext() {
            @Override
            public Expression getVariable(String name) {
                return VARIABLES.get(name);
            }

            @Override
            public boolean hasVariable(String name) {
                return VARIABLES.containsKey(name);
            }
        };
        FunctionReturn functionReturn = new FunctionReturn();
        expression.evaluateTo(context, functionReturn);
        return functionReturn.booleanReturn;
    }

    @Test
    void equalMatrices() throws Exception {
        assertTrue(evaluate("m2 == mat2(1.0)"));
        assertTrue(evaluate("m3 == mat3(1.0)"));
        assertTrue(evaluate("m4 == mat4(1.0)"));
        assertFalse(evaluate("m4 != mat4(1.0)"));
    }

    @Test
    void unequalMatrices() throws Exception {
        assertFalse(evaluate("scaled4 == mat4(1.0)"));
        assertTrue(evaluate("scaled4 != mat4(1.0)"));
        assertFalse(evaluate("m3 == mat3(2.0)"));
        assertTrue(evaluate("m3 != mat3(2.0)"));
        // One differing component is enough.
        assertFalse(evaluate("m2 == mat2(1.0, 0.0, 0.0, 2.0)"));
    }

    @Test
    void mismatchedSizesStayRefused() {
        assertThrows(Exception.class, () -> evaluate("m3 == m4"));
        assertThrows(Exception.class, () -> evaluate("m2 != mat3(1.0)"));
    }
}
