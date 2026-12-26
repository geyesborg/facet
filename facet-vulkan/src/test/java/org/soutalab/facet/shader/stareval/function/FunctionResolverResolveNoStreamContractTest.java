package org.soutalab.facet.shader.stareval.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.expression.Expression;

/**
 * {@code FunctionResolver.resolve} collected the dynamic overloads through
 * a stream into an intermediate list on every call, then copied that list
 * again into the merged result when normal overloads also existed. The
 * result is now filled directly, presized. Order (normal first, then
 * dynamic in registration order), one supplier call each per resolve, a
 * throwing supplier stopping the resolve, and the returned list's
 * mutability must decide exactly as before.
 */
class FunctionResolverResolveNoStreamContractTest {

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

    private static FunctionResolver resolver(List<TypedFunction> normal,
            List<Supplier<? extends TypedFunction>> dynamic) {
        Map<String, Map<Type, List<TypedFunction>>> functions = new LinkedHashMap<>();
        if (normal != null) {
            functions.put("sin", Map.of(Type.Float, normal));
        }
        Map<String, Map<Type, List<Supplier<? extends TypedFunction>>>> dynamicFunctions =
                new LinkedHashMap<>();
        if (dynamic != null) {
            dynamicFunctions.put("sin", Map.of(Type.Float, dynamic));
        }
        return new FunctionResolver(functions, dynamicFunctions);
    }

    @Test
    void normalThenDynamicInOrderSuppliersOnceEach() {
        TypedFunction first = function(Type.Float);
        TypedFunction second = function(Type.Float);
        AtomicInteger calls = new AtomicInteger();
        FunctionResolver resolver = resolver(List.of(first), List.of(
                () -> {
                    calls.incrementAndGet();
                    return second;
                },
                () -> {
                    calls.incrementAndGet();
                    return function(Type.Float);
                }));

        List<? extends TypedFunction> resolved = resolver.resolve("sin", Type.Float);

        assertEquals(3, resolved.size());
        assertSame(first, resolved.get(0));
        assertSame(second, resolved.get(1));
        assertEquals(2, calls.get());
        // The merged list is the caller's own, as the collected one was.
        resolved.remove(0);
        assertEquals(2, resolver.resolve("sin", Type.Float).size() - 1);
        assertEquals(4, calls.get());
    }

    @Test
    void dynamicOnlyAndNormalOnlyAndEmpty() {
        TypedFunction only = function(Type.Float);
        assertEquals(List.of(only),
                resolver(null, List.of(() -> only)).resolve("sin", Type.Float));
        assertEquals(List.of(only),
                resolver(List.of(only), null).resolve("sin", Type.Float));
        assertTrue(resolver(List.of(), List.of()).resolve("sin", Type.Float).isEmpty());
        assertTrue(resolver(null, List.of()).resolve("sin", Type.Float).isEmpty());
        assertTrue(resolver(List.of(only), null).resolve("sin", Type.Int).isEmpty());
        assertThrows(RuntimeException.class,
                () -> resolver(null, null).resolve("sin", Type.Float));
    }

    @Test
    void throwingSupplierStopsResolveAndLaterSuppliersDoNotRun() {
        AtomicInteger later = new AtomicInteger();
        FunctionResolver resolver = resolver(List.of(function(Type.Float)), List.of(
                () -> {
                    throw new IllegalStateException("boom");
                },
                () -> {
                    later.incrementAndGet();
                    return function(Type.Float);
                }));

        assertThrows(IllegalStateException.class,
                () -> resolver.resolve("sin", Type.Float));
        assertEquals(0, later.get());
    }

    @Test
    void eachResolveAsksSuppliersAgainForFreshInstances() {
        FunctionResolver resolver = resolver(null,
                List.of(() -> function(Type.Float)));

        List<? extends TypedFunction> a = resolver.resolve("sin", Type.Float);
        List<? extends TypedFunction> b = resolver.resolve("sin", Type.Float);

        assertEquals(1, a.size());
        assertNotSame(a, b);
        assertNotSame(a.get(0), b.get(0));
        // A dynamic-only result stays mutable, as Collectors.toList was.
        List<TypedFunction> copy = new ArrayList<>(a);
        a.clear();
        assertEquals(1, copy.size());
        assertEquals(1, b.size());
    }
}
