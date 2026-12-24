package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@code recordedValue} after its map's default return became -1 (the absent answer the
 * method already promised), so it answers with one {@code get} instead of a
 * {@code containsKey} probe followed by a {@code get} probe. Every answer must match the
 * guarded form: absent reads -1, a stored value reads back exactly - including the stored
 * 0 and stored -1 a bare sentinel could confuse with absent - and the neighbouring readers
 * ({@code valueOrDefault}, {@code isRecorded}) keep telling stored from absent.
 */
class TextureParameterRecordedValueContractTest {

    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_WRAP_S = 0x2802;
    private static final int GL_TEXTURE_WRAP_T = 0x2803;
    private static final int GL_TEXTURE_LOD_BIAS = 0x8501;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_REPEAT = 0x2901;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;

    @Test
    void absentReadsMinusOneAndDefaultsAreUnchanged() {
        TextureParameterRecord record = new TextureParameterRecord();
        assertEquals(-1, record.recordedValue(7, GL_TEXTURE_WRAP_S));
        assertEquals(-1, record.recordedValue(0, GL_TEXTURE_WRAP_S));
        assertEquals(-1, record.recordedValue(-3, GL_TEXTURE_WRAP_S));
        assertEquals(GL_REPEAT, record.valueOrDefault(7, GL_TEXTURE_WRAP_S));
        assertEquals(GL_LINEAR, record.valueOrDefault(7, GL_TEXTURE_MAG_FILTER));
        assertFalse(record.isRecorded(7, GL_TEXTURE_WRAP_S));
    }

    @Test
    void storedValuesReadBackExactlyIncludingZeroAndMinusOne() {
        TextureParameterRecord record = new TextureParameterRecord();
        record.set(7, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE, "test");
        record.set(7, GL_TEXTURE_WRAP_T, 0, "test");
        record.set(8, GL_TEXTURE_WRAP_S, -1, "test");
        record.set(9, GL_TEXTURE_WRAP_S, Integer.MIN_VALUE, "test");
        assertEquals(GL_CLAMP_TO_EDGE, record.recordedValue(7, GL_TEXTURE_WRAP_S));
        assertEquals(0, record.recordedValue(7, GL_TEXTURE_WRAP_T));
        assertEquals(-1, record.recordedValue(8, GL_TEXTURE_WRAP_S));
        assertEquals(Integer.MIN_VALUE, record.recordedValue(9, GL_TEXTURE_WRAP_S));
        // The stored -1 and stored 0 are still recorded, and still win over GL defaults.
        assertTrue(record.isRecorded(8, GL_TEXTURE_WRAP_S));
        assertTrue(record.isRecorded(7, GL_TEXTURE_WRAP_T));
        assertEquals(-1, record.valueOrDefault(8, GL_TEXTURE_WRAP_S));
        assertEquals(0, record.valueOrDefault(7, GL_TEXTURE_WRAP_T));
        // Neighbouring names and pnames stay absent.
        assertEquals(-1, record.recordedValue(7, GL_TEXTURE_MAG_FILTER));
        assertEquals(-1, record.recordedValue(10, GL_TEXTURE_WRAP_S));
    }

    @Test
    void overwriteForgetAndFloatRoundingKeepTheSameAnswers() {
        TextureParameterRecord record = new TextureParameterRecord();
        record.set(7, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE, "test");
        record.set(7, GL_TEXTURE_WRAP_S, -1, "test");
        assertEquals(-1, record.recordedValue(7, GL_TEXTURE_WRAP_S));
        assertTrue(record.isRecorded(7, GL_TEXTURE_WRAP_S));
        record.set(7, GL_TEXTURE_WRAP_S, GL_REPEAT, "test");
        assertEquals(GL_REPEAT, record.recordedValue(7, GL_TEXTURE_WRAP_S));
        record.forget(7);
        assertEquals(-1, record.recordedValue(7, GL_TEXTURE_WRAP_S));
        assertFalse(record.isRecorded(7, GL_TEXTURE_WRAP_S));
        assertEquals(GL_REPEAT, record.valueOrDefault(7, GL_TEXTURE_WRAP_S));
        // A fractional float pname still rounds into the int record, 0 included.
        record.setFloat(7, GL_TEXTURE_LOD_BIAS, -0.5f, "test");
        assertEquals(0, record.recordedValue(7, GL_TEXTURE_LOD_BIAS));
        assertEquals(-0.5f, record.floatValueOr(7, GL_TEXTURE_LOD_BIAS, 0.0f));
    }
}
