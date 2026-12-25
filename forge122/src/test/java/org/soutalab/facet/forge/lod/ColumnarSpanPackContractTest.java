package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The packed span is a frozen 64-bit table: every field has a documented
 * width, so a value wider than its field must be refused instead of being
 * masked onto a different span (y 256 onto y 0, material 65536 onto air,
 * skyLight 16 onto darkness).
 */
class ColumnarSpanPackContractTest {

    @Test
    void inRangeFieldsRoundTripAtEveryEdge() {
        long span = ColumnarSpan.pack(0, 255, 65535, 0x7FFF, 15, 15, 0x1FF);
        assertEquals(0, ColumnarSpan.yMin(span));
        assertEquals(255, ColumnarSpan.yMax(span));
        assertEquals(65535, ColumnarSpan.materialId(span));
        assertEquals(0x7FFF, ColumnarSpan.tintRgb15(span));
        assertEquals(15, ColumnarSpan.skyLight(span));
        assertEquals(15, ColumnarSpan.blockLight(span));
        assertEquals(0x1FF, ColumnarSpan.flags(span));

        long single = ColumnarSpan.pack(64, 64, 1, ColumnarSpan.TINT_WHITE_RGB15, 0, 0, 0);
        assertEquals(64, ColumnarSpan.yMin(single));
        assertEquals(64, ColumnarSpan.yMax(single));
        assertEquals(1, ColumnarSpan.materialId(single));

        // Material 0 stays packable: the disk reader tolerates stored air
        // spans and downsample2x2 re-packs materials from existing spans.
        assertEquals(0, ColumnarSpan.materialId(
                ColumnarSpan.pack(0, 10, 0, ColumnarSpan.TINT_WHITE_RGB15, 15, 0, 0)));
    }

    @Test
    void packRefusesValuesThatWouldAliasAnotherSpan() {
        int tint = ColumnarSpan.TINT_WHITE_RGB15;
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(256, 255, 1, tint, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(-1, 10, 1, tint, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(0, 256, 1, tint, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(50, 49, 1, tint, 0, 0, 0));
        // 65536 would mask onto material 0 (air); -1 onto 65535.
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(0, 10, 65536, tint, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(0, 10, -1, tint, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(0, 10, 1, 0x8000, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(0, 10, 1, tint, 16, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(0, 10, 1, tint, 0, -1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.pack(0, 10, 1, tint, 0, 0, 0x200));
    }

    @Test
    void withYRangeRefusesAliasingRangesAndKeepsOtherFields() {
        long span = ColumnarSpan.pack(10, 20, 7, ColumnarSpan.TINT_WHITE_RGB15, 15, 3,
                ColumnarSpan.FLAG_LEAF);
        long moved = ColumnarSpan.withYRange(span, 0, 255);
        assertEquals(0, ColumnarSpan.yMin(moved));
        assertEquals(255, ColumnarSpan.yMax(moved));
        assertEquals(7, ColumnarSpan.materialId(moved));
        assertEquals(15, ColumnarSpan.skyLight(moved));
        assertTrue(ColumnarSpan.isLeaf(moved));

        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.withYRange(span, 256, 255));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.withYRange(span, 30, 29));
    }

    @Test
    void packRgb15RefusesChannelsOutsideEightBits() {
        assertEquals(0x7FFF, ColumnarSpan.packRgb15(255, 255, 255));
        assertEquals(0, ColumnarSpan.packRgb15(0, 0, 0));
        // 256 would shift-mask onto channel 0; -1 onto full white.
        assertThrows(IllegalArgumentException.class, () -> ColumnarSpan.packRgb15(256, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> ColumnarSpan.packRgb15(0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> ColumnarSpan.packRgb15(0, 0, 511));
    }

    @Test
    void downsampleStillRepacksStoredAirMaterialSpans() {
        long air = ColumnarSpan.pack(0, 50, 0, ColumnarSpan.TINT_WHITE_RGB15, 15, 0, 0);
        long[] c0 = {air};
        long[] c1 = {air};
        long[] out = new long[4];
        int n = ColumnarSpan.downsample2x2(
                c0, 0, 1, c1, 0, 1,
                new long[0], 0, 0, new long[0], 0, 0,
                1, new ColumnarSpan.DownsampleScratch(), out, 0);
        assertEquals(1, n);
        assertEquals(0, ColumnarSpan.materialId(out[0]));
        assertEquals(50, ColumnarSpan.yMax(out[0]));
    }

    @Test
    void unpackRefusesValuesWiderThanRgb555() {
        assertEquals(255, ColumnarSpan.unpackR8(0x7FFF));
        assertEquals(255, ColumnarSpan.unpackG8(0x7FFF));
        assertEquals(255, ColumnarSpan.unpackB8(0x7FFF));
        assertEquals(0, ColumnarSpan.unpackR8(0));
        assertEquals(0, ColumnarSpan.unpackG8(0));
        assertEquals(0, ColumnarSpan.unpackB8(0));
        // 0x8000 would mask onto black; -1 onto full white.
        assertThrows(IllegalArgumentException.class, () -> ColumnarSpan.unpackR8(0x8000));
        assertThrows(IllegalArgumentException.class, () -> ColumnarSpan.unpackG8(-1));
        assertThrows(IllegalArgumentException.class, () -> ColumnarSpan.unpackB8(0xFFFF));
    }
}
