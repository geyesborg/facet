package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for the lease stamping of the unit-1 1x1 pixel cache
 * (hardening audit q-facet-v040-1637, following PR #1531's lease-generation shape).
 * <p>
 * The cache is keyed by the bare GL texture name, and its removals ride the delete routes
 * that reach the recorder - a deletion on a route that never reaches it would leave the
 * previous owner's pixel standing for a recycled name. These tests execute the production
 * record / forget / read helpers and judge by their return values and map state: a pixel
 * filed under an earlier lease of the name must read as absent once the name's lease
 * generation has moved, and must be dropped by that read.
 */
class Unit1PixelLeaseContractTest {

    private static Int2IntOpenHashMap newPixelMap() {
        Int2IntOpenHashMap map = new Int2IntOpenHashMap();
        // Mirrors the field's absent-key default (L-7, #1561): opaque white reads as absent.
        map.defaultReturnValue(0xFFFFFFFF);
        return map;
    }

    @Test
    void pixelFiledUnderCurrentLeaseReadsBack() {
        Int2IntOpenHashMap pixels = newPixelMap();
        Int2IntOpenHashMap generations = new Int2IntOpenHashMap();
        Lane2ImmediateRecorder.recordUnit1SinglePixel(pixels, generations, 42, 0xFF102030, 3);
        assertEquals(0xFF102030,
                Lane2ImmediateRecorder.unit1SinglePixel(pixels, generations, 42, 3));
    }

    @Test
    void pixelFiledUnderEarlierLeaseReadsAbsentAndIsDropped() {
        Int2IntOpenHashMap pixels = newPixelMap();
        Int2IntOpenHashMap generations = new Int2IntOpenHashMap();
        Lane2ImmediateRecorder.recordUnit1SinglePixel(pixels, generations, 42, 0xFF102030, 3);
        // The name was deleted and handed out again: its lease generation moved to 4, and no
        // deletion route reached the recorder, so the entry is still standing at read time.
        assertEquals(0xFFFFFFFF,
                Lane2ImmediateRecorder.unit1SinglePixel(pixels, generations, 42, 4));
        assertFalse(pixels.containsKey(42), "the lease-stale pixel must be dropped by the read");
        assertFalse(generations.containsKey(42), "the lease-stale stamp must be dropped by the read");
    }

    @Test
    void nameRefiledUnderNewLeaseReadsNewPixel() {
        Int2IntOpenHashMap pixels = newPixelMap();
        Int2IntOpenHashMap generations = new Int2IntOpenHashMap();
        Lane2ImmediateRecorder.recordUnit1SinglePixel(pixels, generations, 42, 0xFF102030, 3);
        Lane2ImmediateRecorder.recordUnit1SinglePixel(pixels, generations, 42, 0xFF405060, 4);
        assertEquals(0xFF405060,
                Lane2ImmediateRecorder.unit1SinglePixel(pixels, generations, 42, 4));
    }

    @Test
    void neverMintedNameKeepsGenerationZeroLease() {
        Int2IntOpenHashMap pixels = newPixelMap();
        Int2IntOpenHashMap generations = new Int2IntOpenHashMap();
        // A name no generation seat ever handed out sits in lease generation 0 on both sides.
        Lane2ImmediateRecorder.recordUnit1SinglePixel(pixels, generations, 7, 0xFF000040, 0);
        assertEquals(0xFF000040,
                Lane2ImmediateRecorder.unit1SinglePixel(pixels, generations, 7, 0));
    }

    @Test
    void forgetDropsPixelAndStamp() {
        Int2IntOpenHashMap pixels = newPixelMap();
        Int2IntOpenHashMap generations = new Int2IntOpenHashMap();
        Lane2ImmediateRecorder.recordUnit1SinglePixel(pixels, generations, 42, 0xFF102030, 3);
        Lane2ImmediateRecorder.forgetUnit1SinglePixel(pixels, generations, 42);
        assertFalse(pixels.containsKey(42));
        assertFalse(generations.containsKey(42));
        assertEquals(0xFFFFFFFF,
                Lane2ImmediateRecorder.unit1SinglePixel(pixels, generations, 42, 3));
    }

    @Test
    void absentNameReadsAbsent() {
        Int2IntOpenHashMap pixels = newPixelMap();
        Int2IntOpenHashMap generations = new Int2IntOpenHashMap();
        assertEquals(0xFFFFFFFF,
                Lane2ImmediateRecorder.unit1SinglePixel(pixels, generations, 99, 1));
    }
}
