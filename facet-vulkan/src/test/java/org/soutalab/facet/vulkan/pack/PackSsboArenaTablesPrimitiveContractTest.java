package org.soutalab.facet.vulkan.pack;

import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.ShaderStorageInfo;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 73 under #1822: {@code bufferHandle} resolves a declared binding
 * number on every storage-buffer descriptor write and {@code fill} probes the
 * same table for every indirect pointer, so both arena tables are primitive
 * fastutil maps keyed by the buffer index instead of boxed
 * {@code LinkedHashMap}s - the constructor already receives the declarations
 * as an {@code Int2ObjectMap} and used to copy them into a boxed table. The
 * linked variant keeps the answers exact: {@code allocate} still creates in
 * declaration order and {@code close} still destroys in creation order, and
 * an absent slot still answers a 0 handle.
 */
class PackSsboArenaTablesPrimitiveContractTest {

    @SuppressWarnings("unchecked")
    private static <V> Int2ObjectLinkedOpenHashMap<V> table(PackSsboArena arena, String name)
            throws Exception {
        Field field = PackSsboArena.class.getDeclaredField(name);
        field.setAccessible(true);
        Object raw = field.get(arena);
        assertTrue(raw instanceof Int2ObjectLinkedOpenHashMap,
                name + " must be a primitive linked Int2Object table, was " + raw.getClass());
        return (Int2ObjectLinkedOpenHashMap<V>) raw;
    }

    @Test
    void declaredTableIsPrimitiveAndKeepsDeclarationOrder() throws Exception {
        Int2ObjectLinkedOpenHashMap<ShaderStorageInfo> declared =
                new Int2ObjectLinkedOpenHashMap<>();
        ShaderStorageInfo seven = new ShaderStorageInfo(64, false, 1.0f, 1.0f);
        ShaderStorageInfo two = new ShaderStorageInfo(128, true, 0.5f, 0.5f);
        ShaderStorageInfo nine = new ShaderStorageInfo(256, false, 1.0f, 1.0f);
        declared.put(7, seven);
        declared.put(2, two);
        declared.put(9, nine);
        // Null context: construction only copies the declarations, no device.
        PackSsboArena arena = new PackSsboArena(null, declared);
        Int2ObjectLinkedOpenHashMap<ShaderStorageInfo> table = table(arena, "declared");
        List<Integer> order = new ArrayList<>();
        table.int2ObjectEntrySet().forEach(entry -> order.add(entry.getIntKey()));
        assertEquals(List.of(7, 2, 9), order,
                "allocate must still create in declaration order, not hash order");
        assertEquals(seven, table.get(7));
        assertEquals(two, table.get(2));
        assertEquals(nine, table.get(9));
        assertNull(table.get(3), "an undeclared index stays absent");
        assertNull(table.get(-1), "a negative index stays absent");
        arena.close();
    }

    @Test
    void buffersTableIsPrimitiveAndAbsentSlotAnswersZero() throws Exception {
        PackSsboArena arena = new PackSsboArena(null, null);
        Int2ObjectLinkedOpenHashMap<?> buffers = table(arena, "buffers");
        assertTrue(buffers.isEmpty(), "nothing is allocated before the first frame");
        assertEquals(0L, arena.bufferHandle(0), "an undeclared slot has no handle");
        assertEquals(0L, arena.bufferHandle(-1));
        assertEquals(0L, arena.bufferHandle(7));
        arena.allocate(1920, 1080);
        assertTrue(arena.allocatedFor(1920, 1080));
        assertTrue(buffers.isEmpty(), "an arena with no declarations allocates no buffers");
        assertEquals(0L, arena.bufferHandle(7), "a declared-nowhere slot still answers 0");
        arena.close();
        assertTrue(buffers.isEmpty(), "close leaves the table empty");
    }
}
