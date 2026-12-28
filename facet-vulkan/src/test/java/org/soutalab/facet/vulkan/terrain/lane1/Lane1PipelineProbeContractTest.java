package org.soutalab.facet.vulkan.terrain.lane1;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 103 (#1822, second round): Lane 1's terrain pipeline table is
 * probed per terrain pass per frame. A colour/depth format pair that fits
 * 20 bits each, with a pass kind under 2^17, packs with the three flags
 * into one long key in a {@link Long2LongOpenHashMap} whose absent answer
 * is -1, so the hit path is one primitive probe and a cached 0 is a
 * single-probe hit. A field outside that domain keeps the exact
 * field-for-field object-key fallback probed through the reusable
 * {@code pipelineLookup} key, whose stored {@code copy()} snapshot the
 * probe's next {@code set} cannot move, exactly as before.
 */
class Lane1PipelineProbeContractTest {

    @Test
    void tableIsPrimitiveValued() throws Exception {
        Field field = Lane1TerrainFrontend.class.getDeclaredField("pipelines");
        assertEquals(Long2LongOpenHashMap.class, field.getType(),
                "pipelines probes by packed long, no key object per pass");
        Field fallback = Lane1TerrainFrontend.class.getDeclaredField("pipelineFallback");
        assertEquals(Object2LongOpenHashMap.class, fallback.getType(),
                "the out-of-domain fallback answers a primitive long");
    }

    @Test
    void packedKeySeparatesEveryField() {
        long base = Lane1TerrainFrontend.pipelinePackedKey(44, 126, 1, false, false, false);
        assertTrue(base >= 0L);
        assertNotEquals(base,
                Lane1TerrainFrontend.pipelinePackedKey(43, 126, 1, false, false, false),
                "colour format separates");
        assertNotEquals(base,
                Lane1TerrainFrontend.pipelinePackedKey(44, 125, 1, false, false, false),
                "depth format separates");
        assertNotEquals(base,
                Lane1TerrainFrontend.pipelinePackedKey(44, 126, 2, false, false, false),
                "pass kind separates");
        assertNotEquals(base,
                Lane1TerrainFrontend.pipelinePackedKey(44, 126, 1, true, false, false),
                "general separates");
        assertNotEquals(base,
                Lane1TerrainFrontend.pipelinePackedKey(44, 126, 1, false, true, false),
                "reversed depth separates");
        assertNotEquals(base,
                Lane1TerrainFrontend.pipelinePackedKey(44, 126, 1, false, false, true),
                "no-dynamic-light separates");
        // Field boundaries: the largest packable values stay packable and
        // distinct, and one past each boundary is unpackable (fallback).
        long max = Lane1TerrainFrontend.pipelinePackedKey(
                (1 << 20) - 1, (1 << 20) - 1, (1 << 17) - 1, true, true, true);
        assertTrue(max >= 0L, "2^20-1 formats and a 2^17-1 kind pack");
        assertNotEquals(max, base);
        assertEquals(-1L, Lane1TerrainFrontend.pipelinePackedKey(
                1 << 20, 126, 1, false, false, false), "2^20 colour format falls back");
        assertEquals(-1L, Lane1TerrainFrontend.pipelinePackedKey(
                44, 1 << 20, 1, false, false, false), "2^20 depth format falls back");
        assertEquals(-1L, Lane1TerrainFrontend.pipelinePackedKey(
                44, 126, 1 << 17, false, false, false), "2^17 kind falls back");
        assertEquals(-1L, Lane1TerrainFrontend.pipelinePackedKey(
                -1, 126, 1, false, false, false), "negative colour format falls back");
        assertEquals(-1L, Lane1TerrainFrontend.pipelinePackedKey(
                44, -1, 1, false, false, false), "negative depth format falls back");
        assertEquals(-1L, Lane1TerrainFrontend.pipelinePackedKey(
                44, 126, -1, false, false, false), "negative kind falls back");
    }

    @Test
    void packedAbsentDiffersFromCachedZeroAndMinusOne() {
        Long2LongOpenHashMap table = Lane1TerrainFrontend.packedPipelineTable();
        long key = Lane1TerrainFrontend.pipelinePackedKey(44, 126, 1, false, false, false);
        assertEquals(-1L, table.get(key), "absent answers -1");
        assertFalse(table.containsKey(key));
        table.put(key, 0L);
        assertEquals(0L, table.get(key), "a cached 0 is a single-probe hit");
        assertTrue(table.containsKey(key));
        long other = Lane1TerrainFrontend.pipelinePackedKey(44, 126, 1, true, false, false);
        table.put(other, -1L);
        assertEquals(-1L, table.get(other));
        assertTrue(table.containsKey(other), "a cached -1 is present, not absent");
    }

    @Test
    void probeHitsOnlyItsExactSnapshot() {
        Object2LongOpenHashMap<Lane1TerrainFrontend.PipelineKey> table =
                new Object2LongOpenHashMap<>();
        Lane1TerrainFrontend.PipelineKey probe =
                new Lane1TerrainFrontend.PipelineKey(0, 0, 0, false, false, false);

        probe.set(44, 126, 1, false, false, false);
        assertEquals(0L, table.getLong(probe), "absent answers 0");
        assertFalse(table.containsKey(probe));

        table.put(probe.copy(), 0x1234L);
        probe.set(44, 126, 1, false, false, false);
        assertEquals(0x1234L, table.getLong(probe),
                "the same colour/depth/kind/general/reversed/noDynLight hits through the reused probe");
        probe.set(43, 126, 1, false, false, false);
        assertEquals(0L, table.getLong(probe), "colour format separates");
        probe.set(44, 125, 1, false, false, false);
        assertEquals(0L, table.getLong(probe), "depth format separates");
        probe.set(44, 126, 2, false, false, false);
        assertEquals(0L, table.getLong(probe), "pass kind separates");
        probe.set(44, 126, 1, true, false, false);
        assertEquals(0L, table.getLong(probe), "general separates");
        probe.set(44, 126, 1, false, true, false);
        assertEquals(0L, table.getLong(probe), "reversed depth separates");
        probe.set(44, 126, 1, false, false, true);
        assertEquals(0L, table.getLong(probe), "no-dynamic-light separates");
        probe.set(44, 126, 1, false, false, false);
        assertEquals(0x1234L, table.getLong(probe),
                "re-setting the probe never moved the stored snapshot");
    }

    @Test
    void cachedZeroStaysDistinguishableFromAbsent() {
        // 0 is VK_NULL_HANDLE as well as the absent answer; the lookup's
        // containsKey second probe on a 0 answer is what keeps a cached 0
        // cached, exactly as the boxed null check kept it.
        Object2LongOpenHashMap<Lane1TerrainFrontend.PipelineKey> table =
                new Object2LongOpenHashMap<>();
        Lane1TerrainFrontend.PipelineKey probe =
                new Lane1TerrainFrontend.PipelineKey(44, 126, 1, false, false, false);
        table.put(probe.copy(), 0L);
        assertEquals(0L, table.getLong(probe));
        assertTrue(table.containsKey(probe), "a cached 0 is present, not absent");
        probe.set(44, 126, 1, true, false, false);
        assertFalse(table.containsKey(probe));
    }

    @Test
    void probeEqualityIsFieldForField() {
        Lane1TerrainFrontend.PipelineKey base =
                new Lane1TerrainFrontend.PipelineKey(44, 126, 1, false, true, false);
        Lane1TerrainFrontend.PipelineKey probe =
                new Lane1TerrainFrontend.PipelineKey(0, 0, 0, false, false, false);
        probe.set(44, 126, 1, false, true, false);
        assertEquals(base, probe);
        assertEquals(base.hashCode(), probe.hashCode());
        assertEquals(base, base.copy());
        assertNotEquals(base,
                new Lane1TerrainFrontend.PipelineKey(44, 126, 1, false, false, false));
        assertNotEquals(base, null);
    }
}
