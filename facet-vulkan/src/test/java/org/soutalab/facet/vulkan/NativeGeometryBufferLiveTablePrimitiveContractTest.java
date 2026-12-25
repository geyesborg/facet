package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 74 under #1822: {@code find(id)} runs on every raw buffer route
 * (glBufferData/SubData, map/unmap, copy, {@code bindId}), so the live table is
 * keyed by the primitive id instead of boxing it into a {@code HashMap} probe.
 * Absent ids still answer null, close still removes exactly its own entry, and
 * nothing iterates the table, so no answer or order changes.
 */
class NativeGeometryBufferLiveTablePrimitiveContractTest {

    @Test
    void liveTableIsPrimitiveKeyed() throws Exception {
        Field live = NativeGeometryBuffer.class.getDeclaredField("LIVE");
        assertTrue(Modifier.isStatic(live.getModifiers()));
        assertEquals(Int2ObjectOpenHashMap.class, live.getType());
    }

    @Test
    void findBindAndCloseAnswersAreUnchanged() {
        NativeGeometryBuffer first = new NativeGeometryBuffer();
        NativeGeometryBuffer second = new NativeGeometryBuffer();
        try {
            assertTrue(first.id() > 0);
            assertTrue(second.id() > 0);
            assertTrue(first.id() != second.id());
            assertSame(first, NativeGeometryBuffer.find(first.id()));
            assertSame(second, NativeGeometryBuffer.find(second.id()));
            assertNull(NativeGeometryBuffer.find(0));
            assertNull(NativeGeometryBuffer.find(-1));
            assertNull(NativeGeometryBuffer.find(Integer.MAX_VALUE));

            NativeGeometryBuffer.bindId(second.id());
            assertSame(second, NativeGeometryBuffer.bound());
            assertEquals(second.id(), NativeGeometryBuffer.boundId());
            NativeGeometryBuffer.bindId(0);
            assertNull(NativeGeometryBuffer.bound());
            assertEquals(0, NativeGeometryBuffer.boundId());

            first.close();
            assertNull(NativeGeometryBuffer.find(first.id()));
            assertSame(second, NativeGeometryBuffer.find(second.id()));
            // Closing again is still a no-op and leaves the survivor filed.
            first.close();
            assertSame(second, NativeGeometryBuffer.find(second.id()));
        } finally {
            NativeGeometryBuffer.unbind();
            first.close();
            second.close();
        }
        assertNull(NativeGeometryBuffer.find(second.id()));
    }
}
