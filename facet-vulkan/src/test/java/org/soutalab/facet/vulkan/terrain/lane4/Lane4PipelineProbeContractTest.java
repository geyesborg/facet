package org.soutalab.facet.vulkan.terrain.lane4;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 102 (#1822): Lane 4's vanilla and pack pipeline tables are probed
 * per LOD pass per frame. A format pair that fits 30 bits each packs with the
 * flags into one long key in a {@link Long2LongOpenHashMap}, so the vanilla
 * hit path is one primitive probe with no key object, hashCode or equals. A
 * format outside that domain, and the pack table whose one-format probe
 * already measured even packed, keep the exact object-key tables, answered
 * by one reusable probe key whose stored snapshot its next {@code set}
 * cannot move.
 */
class Lane4PipelineProbeContractTest {

    @Test
    void tablesArePrimitiveValued() throws Exception {
        Field packed = Lane4LodFrontend.class.getDeclaredField("vanillaPipelines");
        assertEquals(Long2LongOpenHashMap.class, packed.getType(),
                "vanillaPipelines is probed by a packed long key, no key object per pass");
        for (String name : new String[] {"vanillaPipelineFallback", "packPipelines"}) {
            Field field = Lane4LodFrontend.class.getDeclaredField(name);
            assertEquals(Object2LongOpenHashMap.class, field.getType(),
                    name + " keeps out-of-domain formats exact, primitive long values");
        }
    }

    @Test
    void vanillaPackedKeySeparatesEveryField() {
        long base = Lane4LodFrontend.vanillaPipelinePackedKey(44, 126, false, true);
        assertTrue(base >= 0L);
        assertEquals(base, Lane4LodFrontend.vanillaPipelinePackedKey(44, 126, false, true));
        assertNotEquals(base, Lane4LodFrontend.vanillaPipelinePackedKey(43, 126, false, true),
                "colour format separates");
        assertNotEquals(base, Lane4LodFrontend.vanillaPipelinePackedKey(44, 125, false, true),
                "depth format separates");
        assertNotEquals(base, Lane4LodFrontend.vanillaPipelinePackedKey(44, 126, true, true),
                "blend separates");
        assertNotEquals(base, Lane4LodFrontend.vanillaPipelinePackedKey(44, 126, false, false),
                "depth convention separates");
        assertTrue(Lane4LodFrontend.vanillaPipelinePackedKey(
                (1 << 30) - 1, (1 << 30) - 1, true, true) >= 0L,
                "the largest 30-bit formats still pack");
        assertEquals(0L, Lane4LodFrontend.vanillaPipelinePackedKey(0, 0, false, false));
    }

    @Test
    void outOfDomainFormatsStayUnpackable() {
        assertEquals(-1L, Lane4LodFrontend.vanillaPipelinePackedKey(1 << 30, 126, false, true));
        assertEquals(-1L, Lane4LodFrontend.vanillaPipelinePackedKey(44, 1 << 30, false, true));
        assertEquals(-1L, Lane4LodFrontend.vanillaPipelinePackedKey(-1, 126, false, true));
        assertEquals(-1L, Lane4LodFrontend.vanillaPipelinePackedKey(44, Integer.MIN_VALUE, false, true));
    }

    @Test
    void packedTableAbsentIsMinusOneAndCachedZeroHits() throws Exception {
        Method factory = Lane4LodFrontend.class.getDeclaredMethod("packedPipelineTable");
        factory.setAccessible(true);
        Long2LongOpenHashMap table = (Long2LongOpenHashMap) factory.invoke(null);
        long key = Lane4LodFrontend.vanillaPipelinePackedKey(44, 126, false, true);
        assertEquals(-1L, table.get(key), "absent answers -1");
        assertFalse(table.containsKey(key));
        table.put(key, 0L);
        assertEquals(0L, table.get(key), "a cached 0 is a hit, not the absent answer");
        assertTrue(table.containsKey(key));
        long other = Lane4LodFrontend.vanillaPipelinePackedKey(44, 126, true, true);
        table.put(other, -1L);
        assertEquals(-1L, table.get(other));
        assertTrue(table.containsKey(other), "a cached -1 stays distinguishable from absent");
    }

    @Test
    void vanillaProbeHitsOnlyItsExactSnapshot() {
        Object2LongOpenHashMap<Lane4LodFrontend.VanillaPipelineKey> table =
                new Object2LongOpenHashMap<>();
        Lane4LodFrontend.VanillaPipelineKey probe = new Lane4LodFrontend.VanillaPipelineKey();

        probe.set(44, 126, false, true);
        assertEquals(0L, table.getLong(probe), "absent answers 0");
        assertFalse(table.containsKey(probe));

        table.put(probe.snapshot(), 0x1234L);
        assertEquals(0x1234L, table.getLong(probe.set(44, 126, false, true)),
                "the same colour/depth/blend/convention hits through the reused probe");
        assertEquals(0L, table.getLong(probe.set(43, 126, false, true)), "colour format separates");
        assertEquals(0L, table.getLong(probe.set(44, 125, false, true)), "depth format separates");
        assertEquals(0L, table.getLong(probe.set(44, 126, true, true)), "blend separates");
        assertEquals(0L, table.getLong(probe.set(44, 126, false, false)), "depth convention separates");
        assertEquals(0x1234L, table.getLong(probe.set(44, 126, false, true)),
                "re-setting the probe never moved the stored snapshot");
    }

    @Test
    void packProbeHitsOnlyItsExactSnapshot() {
        Object2LongOpenHashMap<Lane4LodFrontend.PackPipelineKey> table =
                new Object2LongOpenHashMap<>();
        Lane4LodFrontend.PackPipelineKey probe = new Lane4LodFrontend.PackPipelineKey();

        probe.set(44, true);
        assertEquals(0L, table.getLong(probe), "absent answers 0");
        table.put(probe.snapshot(), 0x5678L);
        assertEquals(0x5678L, table.getLong(probe.set(44, true)));
        assertEquals(0L, table.getLong(probe.set(44, false)), "blend separates");
        assertEquals(0L, table.getLong(probe.set(43, true)), "colour format separates");
        assertEquals(0x5678L, table.getLong(probe.set(44, true)),
                "re-setting the probe never moved the stored snapshot");
    }

    @Test
    void cachedZeroStaysDistinguishableFromAbsent() {
        // 0 is VK_NULL_HANDLE as well as the absent answer; the lookup's
        // containsKey second probe is what keeps a cached 0 cached, exactly
        // as the boxed computeIfAbsent kept it.
        Object2LongOpenHashMap<Lane4LodFrontend.PackPipelineKey> table =
                new Object2LongOpenHashMap<>();
        Lane4LodFrontend.PackPipelineKey probe = new Lane4LodFrontend.PackPipelineKey().set(44, false);
        table.put(probe.snapshot(), 0L);
        assertEquals(0L, table.getLong(probe));
        assertTrue(table.containsKey(probe), "a cached 0 is present, not absent");
        assertFalse(table.containsKey(probe.set(44, true)));
    }

    @Test
    void probeEqualityIsFieldForField() {
        Lane4LodFrontend.VanillaPipelineKey base =
                new Lane4LodFrontend.VanillaPipelineKey(44, 126, false, true);
        assertEquals(base, new Lane4LodFrontend.VanillaPipelineKey().set(44, 126, false, true));
        assertEquals(base.hashCode(),
                new Lane4LodFrontend.VanillaPipelineKey().set(44, 126, false, true).hashCode());
        assertNotEquals(base, new Lane4LodFrontend.VanillaPipelineKey(44, 126, false, false));
        assertNotEquals(base, new Lane4LodFrontend.PackPipelineKey(44, false),
                "the two tables' keys never compare equal across kinds");
        assertNotEquals(base, null);
    }
}
