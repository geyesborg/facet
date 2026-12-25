package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@code valueOrDefault} / {@code floatValueOr} after they stopped probing
 * {@code containsKey} before every {@code get}: the int map's default return is -1 and the
 * float map's is 0.0f, so one {@code get} answers every hit except the ambiguous one
 * (stored -1, stored 0.0f/-0.0f), where {@code containsKey} still tells stored from absent.
 * Every answer must match the guarded form exactly, including a stored NaN, which is
 * non-zero for this purpose and must not fall through to the fallback.
 */
class TextureParameterValueOrDefaultSingleProbeContractTest {

    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_WRAP_S = 0x2802;
    private static final int GL_TEXTURE_WRAP_T = 0x2803;
    private static final int GL_TEXTURE_MIN_LOD = 0x813A;
    private static final int GL_TEXTURE_MAX_LOD = 0x813B;
    private static final int GL_TEXTURE_LOD_BIAS = 0x8501;
    private static final int GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_REPEAT = 0x2901;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;

    @Test
    void absentAnswersDefaultsAndFallbacks() {
        TextureParameterRecord record = new TextureParameterRecord();
        assertEquals(GL_REPEAT, record.valueOrDefault(7, GL_TEXTURE_WRAP_S));
        assertEquals(GL_LINEAR, record.valueOrDefault(7, GL_TEXTURE_MAG_FILTER));
        assertEquals(0, record.valueOrDefault(7, 0x84CD));
        assertEquals(GL_REPEAT, record.valueOrDefault(0, GL_TEXTURE_WRAP_S));
        assertEquals(GL_REPEAT, record.valueOrDefault(-3, GL_TEXTURE_WRAP_S));
        assertEquals(1000.0f, record.floatValueOr(7, GL_TEXTURE_MAX_LOD, 1000.0f));
        assertEquals(-1000.0f, record.floatValueOr(0, GL_TEXTURE_MIN_LOD, -1000.0f));
        assertEquals(1.0f, record.floatValueOr(-3, GL_TEXTURE_MAX_ANISOTROPY_EXT, 1.0f));
    }

    @Test
    void storedIntValuesWinOverDefaultsIncludingMinusOneAndZero() {
        TextureParameterRecord record = new TextureParameterRecord();
        record.set(7, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE, "test");
        record.set(7, GL_TEXTURE_WRAP_T, 0, "test");
        record.set(8, GL_TEXTURE_WRAP_S, -1, "test");
        record.set(9, GL_TEXTURE_WRAP_S, Integer.MIN_VALUE, "test");
        assertEquals(GL_CLAMP_TO_EDGE, record.valueOrDefault(7, GL_TEXTURE_WRAP_S));
        assertEquals(0, record.valueOrDefault(7, GL_TEXTURE_WRAP_T));
        // The ambiguous answer: a stored -1 is recorded and wins over GL's REPEAT default,
        // while the same pname on a neighbouring texture still answers the default.
        assertEquals(-1, record.valueOrDefault(8, GL_TEXTURE_WRAP_S));
        assertEquals(GL_REPEAT, record.valueOrDefault(10, GL_TEXTURE_WRAP_S));
        assertEquals(Integer.MIN_VALUE, record.valueOrDefault(9, GL_TEXTURE_WRAP_S));
        record.forget(8);
        assertEquals(GL_REPEAT, record.valueOrDefault(8, GL_TEXTURE_WRAP_S));
    }

    @Test
    void storedFloatValuesWinOverFallbacksIncludingZeroNegativeZeroAndNaN() {
        TextureParameterRecord record = new TextureParameterRecord();
        record.setFloat(7, GL_TEXTURE_LOD_BIAS, -0.5f, "test");
        record.setFloat(7, GL_TEXTURE_MAX_LOD, 0.0f, "test");
        record.setFloat(8, GL_TEXTURE_LOD_BIAS, -0.0f, "test");
        record.setFloat(9, GL_TEXTURE_LOD_BIAS, Float.NaN, "test");
        assertEquals(-0.5f, record.floatValueOr(7, GL_TEXTURE_LOD_BIAS, 3.0f));
        // The ambiguous answers: stored 0.0f and -0.0f are recorded and win over the
        // fallback, with the sign of zero preserved bit for bit.
        assertEquals(0, Float.floatToRawIntBits(record.floatValueOr(7, GL_TEXTURE_MAX_LOD, 1000.0f)));
        assertEquals(Float.floatToRawIntBits(-0.0f),
                Float.floatToRawIntBits(record.floatValueOr(8, GL_TEXTURE_LOD_BIAS, 3.0f)));
        assertTrue(Float.isNaN(record.floatValueOr(9, GL_TEXTURE_LOD_BIAS, 3.0f)));
        // An int-spelled float pname records into both seats, 0 included.
        record.set(10, GL_TEXTURE_MAX_ANISOTROPY_EXT, 0, "test");
        assertEquals(0, Float.floatToRawIntBits(
                record.floatValueOr(10, GL_TEXTURE_MAX_ANISOTROPY_EXT, 1.0f)));
        record.forget(7);
        assertEquals(1000.0f, record.floatValueOr(7, GL_TEXTURE_MAX_LOD, 1000.0f));
        assertEquals(3.0f, record.floatValueOr(7, GL_TEXTURE_LOD_BIAS, 3.0f));
    }
}
