package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The {@code -Dfacet.vulkan.modelSegmentRecords} token is accumulated
 * in its ASCII-digit validation scan instead of rescanning with
 * {@code Integer.parseInt}. Resolution is unchanged: signed and
 * leading-zero spellings parse, the int bounds land, and overflow or
 * a non-digit anywhere (even after overflowing digits) falls back to
 * the default rather than clamping.
 */
class ModelRecordCapacitySinglePassContractTest {

    @Test
    void signedAndLeadingZeroValuesUnchanged() {
        assertEquals(8192, ModelRecordCapacity.resolve("8192"));
        assertEquals(8192, ModelRecordCapacity.resolve("+8192"));
        assertEquals(8192, ModelRecordCapacity.resolve("0008192"));
        assertEquals(8192, ModelRecordCapacity.resolve("  +0008192\t"));
        assertEquals(ModelRecordCapacity.MIN, ModelRecordCapacity.resolve("-8192"));
        assertEquals(ModelRecordCapacity.MIN, ModelRecordCapacity.resolve("-0"));
    }

    @Test
    void intBoundsLandAndOverflowFallsBack() {
        assertEquals(ModelRecordCapacity.MAX, ModelRecordCapacity.resolve("2147483647"));
        assertEquals(ModelRecordCapacity.MIN, ModelRecordCapacity.resolve("-2147483648"));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("2147483648"));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("-2147483649"));
        assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve("99999999999999999999"));
        assertEquals(ModelRecordCapacity.MAX, ModelRecordCapacity.resolve("00000000002147483647"));
    }

    @Test
    void nonDigitRefusesEvenAfterOverflow() {
        for (String value : new String[] {"+", "-", "++8192", "8192x", "9999999999x",
                "-9999999999x", "٨١٩٢", "８１９２", "8 192"}) {
            assertEquals(ModelRecordCapacity.DEFAULT, ModelRecordCapacity.resolve(value), value);
        }
    }
}
