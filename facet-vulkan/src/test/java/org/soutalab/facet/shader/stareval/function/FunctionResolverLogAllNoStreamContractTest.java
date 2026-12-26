package org.soutalab.facet.shader.stareval.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.expression.Expression;

/**
 * {@code FunctionResolver.logAllFunctions} materialized the dynamic
 * overloads through nested stream collectors into a {@code HashMap}, so
 * dynamic-only return types printed in hash order instead of the
 * registration order the frozen tables keep, and every supplier list was
 * collected into an intermediate before the put. Each list is now filled
 * directly, presized, in registration order. A dynamic entry still
 * replaces a normal entry of the same type in place, suppliers still run
 * once each in order, and a throwing supplier still stops the log before
 * that name prints anything.
 */
class FunctionResolverLogAllNoStreamContractTest {

    private static TypedFunction function(Type returnType, int priority) {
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

            @Override
            public int priority() {
                return priority;
            }
        };
    }

    private static String log(FunctionResolver resolver) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream original = System.out;
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            resolver.logAllFunctions();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    void dynamicReplacesNormalInPlaceAndNewTypesAppendInRegistrationOrder() {
        Map<Type, List<TypedFunction>> normal = new LinkedHashMap<>();
        normal.put(Type.Float, List.of(function(Type.Float, 1)));
        normal.put(Type.Int, List.of(function(Type.Int, 2)));
        AtomicInteger calls = new AtomicInteger();
        Map<Type, List<Supplier<? extends TypedFunction>>> dynamic = new LinkedHashMap<>();
        dynamic.put(Type.Boolean, List.of(() -> {
            calls.incrementAndGet();
            return function(Type.Boolean, 3);
        }));
        dynamic.put(Type.Float, List.of(
                () -> {
                    calls.incrementAndGet();
                    return function(Type.Float, 4);
                },
                () -> {
                    calls.incrementAndGet();
                    return function(Type.Float, 5);
                }));
        FunctionResolver resolver = new FunctionResolver(
                Map.of("sin", normal), Map.of("sin", dynamic));

        // Float keeps its normal-table position but prints the dynamic
        // overloads; Int is untouched; Boolean appends after both.
        assertEquals(
                "float sin() (priority: 4, pure:yes)\n"
                        + "float sin() (priority: 5, pure:yes)\n"
                        + "\n"
                        + "int sin() (priority: 2, pure:yes)\n"
                        + "\n"
                        + "bool sin() (priority: 3, pure:yes)\n"
                        + "\n"
                        + "\n",
                log(resolver));
        assertEquals(3, calls.get());
    }

    @Test
    void namesPrintNormalFirstThenDynamicOnlyAndEmptyListsPrintBlankSections() {
        Map<String, Map<Type, List<TypedFunction>>> functions = new LinkedHashMap<>();
        functions.put("cos", Map.of(Type.Float, List.of(function(Type.Float, 1))));
        Map<String, Map<Type, List<Supplier<? extends TypedFunction>>>> dynamic =
                new LinkedHashMap<>();
        dynamic.put("cos", Map.of(Type.Int, List.of()));
        dynamic.put("tan", Map.of(Type.Float,
                List.of(() -> function(Type.Float, 2))));
        FunctionResolver resolver = new FunctionResolver(functions, dynamic);

        assertEquals(
                "float cos() (priority: 1, pure:yes)\n"
                        + "\n"
                        + "\n"
                        + "\n"
                        + "float tan() (priority: 2, pure:yes)\n"
                        + "\n"
                        + "\n",
                log(resolver));
        assertEquals("", log(new FunctionResolver(Map.of(), Map.of())));
    }

    @Test
    void throwingSupplierStopsBeforeThatNamePrintsAndLaterSuppliersDoNotRun() {
        Map<String, Map<Type, List<TypedFunction>>> functions = new LinkedHashMap<>();
        functions.put("cos", Map.of(Type.Float, List.of(function(Type.Float, 1))));
        functions.put("sin", Map.of(Type.Float, List.of(function(Type.Float, 2))));
        AtomicInteger later = new AtomicInteger();
        Map<Type, List<Supplier<? extends TypedFunction>>> dynamic = new LinkedHashMap<>();
        dynamic.put(Type.Int, List.of(
                () -> {
                    throw new IllegalStateException("boom");
                },
                () -> {
                    later.incrementAndGet();
                    return function(Type.Int, 3);
                }));
        FunctionResolver resolver = new FunctionResolver(
                functions, Map.of("sin", dynamic));

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream original = System.out;
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            assertThrows(IllegalStateException.class, resolver::logAllFunctions);
        } finally {
            System.setOut(original);
        }
        String printed = buffer.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(printed.contains("cos()"), printed);
        assertTrue(!printed.contains("sin()"), printed);
        assertEquals(0, later.get());
    }
}
