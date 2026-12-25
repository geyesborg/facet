package org.soutalab.facet.shader.stareval.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.expression.Expression;

/**
 * {@code FunctionResolver.Builder} accepted a null registration and
 * filed it: a null function made every later {@code build()} throw, a
 * function answering a null return type (or a null name / return type)
 * landed where no {@code resolve()} can reach it, and a null dynamic
 * supplier only surfaced as an NPE inside {@code resolve()}. Each null
 * is now refused at registration, before the builder's tables change,
 * so the registrations around it still build and resolve.
 */
class FunctionResolverBuilderNullRegistrationContractTest {

    private static TypedFunction function(Type returnType) {
        return new TypedFunction() {
            @Override
            public Type getReturnType() {
                return returnType;
            }

            @Override
            public Parameter[] getParameters() {
                return new Parameter[0];
            }

            @Override
            public void evaluateTo(Expression[] params, FunctionContext context,
                    FunctionReturn functionReturn) {
            }
        };
    }

    @Test
    void nullNormalRegistrationIsRefusedAndBuilderStillBuilds() {
        FunctionResolver.Builder builder = new FunctionResolver.Builder();
        TypedFunction sin = function(Type.Float);
        builder.add("sin", sin);

        assertThrows(NullPointerException.class, () -> builder.add(null, function(Type.Float)));
        assertThrows(NullPointerException.class, () -> builder.add("cos", null));
        assertThrows(NullPointerException.class, () -> builder.addFunction("tan", null));
        assertThrows(NullPointerException.class, () -> builder.add("abs", function(null)));

        FunctionResolver resolver = builder.build();
        assertEquals(List.of(sin), resolver.resolve("sin", Type.Float));
        assertTrue(resolver.resolve("sin", Type.Int).isEmpty());
        assertThrows(RuntimeException.class, () -> resolver.resolve("cos", Type.Float));
        assertThrows(RuntimeException.class, () -> resolver.resolve("tan", Type.Float));
        assertThrows(RuntimeException.class, () -> resolver.resolve("abs", Type.Float));
    }

    @Test
    void nullDynamicRegistrationIsRefusedAndBuilderStillBuilds() {
        FunctionResolver.Builder builder = new FunctionResolver.Builder();
        TypedFunction smooth = function(Type.Float);
        builder.addDynamic("smooth", Type.Float, () -> smooth);

        assertThrows(NullPointerException.class,
                () -> builder.addDynamic(null, Type.Float, () -> function(Type.Float)));
        assertThrows(NullPointerException.class,
                () -> builder.addDynamic("noise", null, () -> function(Type.Float)));
        assertThrows(NullPointerException.class,
                () -> builder.addDynamic("noise", Type.Float, null));
        assertThrows(NullPointerException.class,
                () -> builder.addDynamicFunction("noise", Type.Float, null));

        FunctionResolver resolver = builder.build();
        assertEquals(List.of(smooth), resolver.resolve("smooth", Type.Float));
        assertThrows(RuntimeException.class, () -> resolver.resolve("noise", Type.Float));
    }

    @Test
    void validRegistrationsStillCombineInOrder() {
        FunctionResolver.Builder builder = new FunctionResolver.Builder();
        TypedFunction normal = function(Type.Float);
        TypedFunction dynamic = function(Type.Float);
        builder.add("sin", normal);
        builder.addDynamic("sin", Type.Float, () -> dynamic);

        FunctionResolver resolver = builder.build();

        assertEquals(List.of(normal, dynamic), resolver.resolve("sin", Type.Float));
        assertTrue(resolver.resolve("sin", Type.Int).isEmpty());
    }
}
