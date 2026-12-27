package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The int and float default tables must answer one GL initial state. The float pnames
 * start at -1000 / 1000 / 0 / 1, so an int query on a fresh texture converts those same
 * values; the int table used to fall through to 0 for all four, telling an int reader
 * the LOD range was clamped to [0, 0] with no anisotropy.
 */
class TextureParameterIntDefaultFloatPnameContractTest {

    private static final int GL_TEXTURE_MIN_LOD = 0x813A;
    private static final int GL_TEXTURE_MAX_LOD = 0x813B;
    private static final int GL_TEXTURE_LOD_BIAS = 0x8501;
    private static final int GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE;

    @Test
    void unsetFloatPnamesAnswerGlInitialValuesToIntReaders() {
        TextureParameterRecord record = new TextureParameterRecord();
        assertEquals(-1000, record.valueOrDefault(7, GL_TEXTURE_MIN_LOD));
        assertEquals(1000, record.valueOrDefault(7, GL_TEXTURE_MAX_LOD));
        assertEquals(0, record.valueOrDefault(7, GL_TEXTURE_LOD_BIAS));
        assertEquals(1, record.valueOrDefault(7, GL_TEXTURE_MAX_ANISOTROPY_EXT));
        assertFalse(record.isRecorded(7, GL_TEXTURE_MIN_LOD));
    }

    @Test
    void intDefaultsAgreeWithFloatDefaultsForEveryFloatPname() {
        int[] floatPnames = {
            GL_TEXTURE_MIN_LOD, GL_TEXTURE_MAX_LOD,
            GL_TEXTURE_LOD_BIAS, GL_TEXTURE_MAX_ANISOTROPY_EXT
        };
        for (int pname : floatPnames) {
            assertEquals(Math.round(TextureParameterRecord.defaultFloatValue(pname)),
                    TextureParameterRecord.defaultValue(pname),
                    "pname 0x" + Integer.toHexString(pname));
        }
    }

    @Test
    void recordedFloatPnameStillWinsOverTheDefault() {
        TextureParameterRecord record = new TextureParameterRecord();
        record.set(7, GL_TEXTURE_MAX_LOD, 4, "test");
        assertEquals(4, record.valueOrDefault(7, GL_TEXTURE_MAX_LOD));
        record.setFloat(7, GL_TEXTURE_MIN_LOD, -2.0f, "test");
        assertEquals(-2, record.valueOrDefault(7, GL_TEXTURE_MIN_LOD));
    }

    @Test
    void unknownPnameStillAnswersZero() {
        assertEquals(0, TextureParameterRecord.defaultValue(0x84CD));
        assertEquals(0, new TextureParameterRecord().valueOrDefault(7, 0x84CD));
    }
}
