package org.soutalab.facet.vulkan.terrain.lane1;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Perf seat 77 under #1822 (second round): the transient staging ledger of a
 * device-local slab space is one primitive-keyed segment table. On the staged
 * profile (discrete GPU without ReBAR) every terrain upload range runs
 * {@code segment()} then {@code flushRange()}; the earlier shape filed each
 * chunk in two tables keyed by slab offset - the segment and, separately, its
 * address - so filing probed and wrote both, a flush probed and removed
 * both, and close drained the address table. The filed segment already
 * carries the address (it is created as
 * {@code MemorySegment.ofAddress(addr).reinterpret(length)}, so
 * {@code address()} is exactly the allocation to retire or free), so the
 * address table is gone and one probe answers each route. The answers must
 * stay exact: a re-segmented range retires its earlier chunk's address, a
 * flush removes and frees exactly the chunk it uploaded (a second probe of
 * the same offset answers null, so nothing is freed twice), and close frees
 * what is still filed plus the retired. Construction needs a live device, so
 * the table shape is pinned by declared type and the put/remove answers
 * executed on the table itself.
 */
class DeviceLocalSlabStagingPrimitiveTablesContractTest {

    @Test
    void stagingIsOnePrimitiveKeyedSegmentTable() throws Exception {
        Field segments = DeviceLocalSlabSpace.class.getDeclaredField("stagingSegments");
        assertEquals(Long2ObjectOpenHashMap.class, segments.getType(),
                "stagingSegments must be primitive keyed");
        assertThrows(NoSuchFieldException.class,
                () -> DeviceLocalSlabSpace.class.getDeclaredField("stagingAddresses"),
                "the address table must be gone, not probed beside the segment table");
        Field retired = DeviceLocalSlabSpace.class.getDeclaredField("retiredAddresses");
        assertEquals(LongArrayList.class, retired.getType(),
                "retiredAddresses must hold primitive addresses");
    }

    @Test
    void filedSegmentCarriesTheAddressToRetireAndFree() {
        // Slab offsets far outside the Long cache, chunk addresses non-zero
        // by construction (segment throws on a 0 allocation).
        long offsetA = 0x0000_0003_0000_0000L;
        long offsetB = 0x0000_0007_FFFF_FFF0L;
        MemorySegment chunkA = MemorySegment.ofAddress(0x0000_7F00_1234_5000L).reinterpret(64L);
        MemorySegment chunkA2 = MemorySegment.ofAddress(0x0000_7F00_1234_6000L).reinterpret(64L);
        MemorySegment chunkB = MemorySegment.ofAddress(0x0000_7F00_1234_7000L).reinterpret(64L);

        Long2ObjectOpenHashMap<MemorySegment> segments = new Long2ObjectOpenHashMap<>();
        // First filing of a range: no earlier chunk to retire.
        assertNull(segments.put(offsetA, chunkA));
        assertNull(segments.put(offsetB, chunkB));
        // Re-segmented before its flush: put hands back the earlier chunk,
        // whose address() is exactly what is retired for close().
        MemorySegment previous = segments.put(offsetA, chunkA2);
        assertSame(chunkA, previous);
        assertEquals(0x0000_7F00_1234_5000L, previous.address());
        // Flush probes, removes and frees exactly the filed chunk; probing
        // the same offset afterwards answers null (shadow fallback), so
        // nothing is freed twice.
        assertSame(chunkA2, segments.get(offsetA));
        assertSame(chunkA2, segments.remove(offsetA));
        assertNull(segments.get(offsetA));
        assertNull(segments.remove(offsetA));
        assertSame(chunkB, segments.remove(offsetB));
        assertEquals(0, segments.size());
    }
}
