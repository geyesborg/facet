/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A cached repack hit is bound verbatim on every later lookup, so the frozen
 * entry must name a real buffer span: a zero (VK_NULL_HANDLE) buffer, a
 * negative offset, or a non-positive vertex count can never be a staged draw
 * and must be refused at construction instead of freezing into the table.
 */
class PackRepackCacheHitContractTest {

    @Test
    void validHitKeepsItsSpan() {
        var hit = new PackRepackCache.Hit(0x1000L, 64L, 180, false);
        assertEquals(0x1000L, hit.buffer());
        assertEquals(64L, hit.offset());
        assertEquals(180, hit.vertexCount());
        var persistent = new PackRepackCache.Hit(1L, 0L, 1, true);
        assertTrue(persistent.persistent());
    }

    @Test
    void zeroBufferHitIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new PackRepackCache.Hit(0L, 0L, 180, false));
    }

    @Test
    void negativeOffsetHitIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new PackRepackCache.Hit(0x1000L, -1L, 180, false));
    }

    @Test
    void nonPositiveVertexCountHitIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new PackRepackCache.Hit(0x1000L, 0L, 0, false));
        assertThrows(IllegalArgumentException.class,
                () -> new PackRepackCache.Hit(0x1000L, 0L, -4, true));
    }

    @Test
    void recordIntraFrameRefusesAnUnbindableSpan() {
        try (PackRepackCache cache = new PackRepackCache(null, null, 2)) {
            var attrs = List.of(new PackVertexRepack.Attribute(
                    "iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0));
            var constants = new PackVertexRepack.DrawConstants(
                    new float[]{1, 1, 1, 1}, null, new float[]{240, 240});
            var key = cache.buildKey(new byte[112], 8, PackVertexRepack.GL_QUADS,
                    -1, -1, constants, attrs);
            assertThrows(IllegalArgumentException.class,
                    () -> cache.recordIntraFrame(key, 0L, 0L, 4));
        }
    }
}
