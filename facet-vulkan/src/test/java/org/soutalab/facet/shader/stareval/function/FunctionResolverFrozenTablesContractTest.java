package org.soutalab.facet.shader.stareval.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.expression.Expression;

/**
 * {@code FunctionResolver} retained the caller's tables verbatim, and
 * {@code Builder.build()} handed over its live {@code dynamicFunctions}
 * table - so adding a dynamic function after {@code build()}, mutating a
 * producer table, or mutating the overload list {@code resolve()} hands
 * out moved the installed resolver. Both tables now deep-freeze at
 * construction, keeping producer (registration) iteration order.
 */
class FunctionResolverFrozenTablesContractTest {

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
    void builderMutationAfterBuildDoesNotMoveInstalledResolver() {
        FunctionResolver.Builder builder = new FunctionResolver.Builder();
        TypedFunction first = function(Type.Float);
        builder.addDynamic("sin", Type.Float, () -> first);
        FunctionResolver resolver = builder.build();

        builder.addDynamic("sin", Type.Float, () -> function(Type.Float));
        builder.addDynamic("cos", Type.Float, () -> function(Type.Float));

        assertEquals(List.of(first), resolver.resolve("sin", Type.Float));
        assertThrows(RuntimeException.class, () -> resolver.resolve("cos", Type.Float));
    }

    @Test
    void producerMutationAndHandedOutListDoNotMoveInstalledResolver() {
        TypedFunction first = function(Type.Float);
        List<TypedFunction> overloads = new ArrayList<>(List.of(first));
        Map<Type, List<TypedFunction>> byType = new LinkedHashMap<>();
        byType.put(Type.Float, overloads);
        Map<String, Map<Type, List<TypedFunction>>> functions = new LinkedHashMap<>();
        functions.put("sin", byType);
        Map<String, Map<Type, List<Supplier<? extends TypedFunction>>>> dynamic =
                new LinkedHashMap<>();

        FunctionResolver resolver = new FunctionResolver(functions, dynamic);

        overloads.add(function(Type.Float));
        byType.put(Type.Int, new ArrayList<>(List.of(function(Type.Int))));
        functions.put("cos", new LinkedHashMap<>());
        dynamic.put("tan", new LinkedHashMap<>());

        assertEquals(List.of(first), resolver.resolve("sin", Type.Float));
        assertTrue(resolver.resolve("sin", Type.Int).isEmpty());
        assertThrows(RuntimeException.class, () -> resolver.resolve("cos", Type.Float));
        assertThrows(RuntimeException.class, () -> resolver.resolve("tan", Type.Float));
        assertThrows(UnsupportedOperationException.class,
                () -> resolver.resolve("sin", Type.Float).clear());
    }

    @Test
    void normalAndDynamicOverloadsStillCombineInOrder() {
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
