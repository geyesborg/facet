package org.soutalab.facet.vulkan;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the border-colour side-record's table shape beside its answers: the
 * scalar side-records in {@link TextureParameterRecord} are primitive-keyed,
 * and the border table now is too, so the setter's cap probe, the mirror's
 * read and forget stop boxing a texture name that runs past the Integer
 * cache. Recorded/absent, overwrite, per-name isolation, the version bump
 * and forget must answer exactly as the boxed table did.
 */
class TextureParameterBorderColorsPrimitiveTableContractTest {

    @Test
    void borderColourTableIsPrimitiveKeyed() throws Exception {
        Field field = TextureParameterRecord.class.getDeclaredField("borderColors");
        assertEquals(it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap.class, field.getType(),
                "the border-colour table keys the texture name primitively, like the"
                        + " scalar side-records beside it");
    }

    @Test
    void recordedColourReadsBackPerNamePastTheIntegerCache() {
        TextureParameterRecord record = new TextureParameterRecord();
        float[] out = {9.0f, 9.0f, 9.0f, 9.0f};
        int name = 100_000;
        assertFalse(record.borderColor(name, out), "unrecorded reads GL's initial colour");
        assertArrayEquals(new float[] {0.0f, 0.0f, 0.0f, 0.0f}, out);

        record.setBorderColor(name, 1.0f, 0.5f, 0.25f, 1.0f, "test");
        assertEquals(1, record.version(name),
                "a border change bumps the version so the mirror re-confirms its sampler");
        assertTrue(record.borderColor(name, out));
        assertArrayEquals(new float[] {1.0f, 0.5f, 0.25f, 1.0f}, out);

        assertFalse(record.borderColor(name + 1, out), "the colour is per texture name");
        assertArrayEquals(new float[] {0.0f, 0.0f, 0.0f, 0.0f}, out);

        record.setBorderColor(name, 0.0f, 0.0f, 0.0f, 0.0f, "test");
        assertTrue(record.borderColor(name, out),
                "a recorded transparent black is still a recorded colour");
        assertArrayEquals(new float[] {0.0f, 0.0f, 0.0f, 0.0f}, out);
        assertEquals(2, record.version(name));
    }

    @Test
    void hugeAndUnboundNamesKeepTheirAnswersAndForgetDropsOnlyThatName() {
        TextureParameterRecord record = new TextureParameterRecord();
        float[] out = new float[4];
        int huge = Integer.MAX_VALUE;
        record.setBorderColor(huge, 0.25f, 0.5f, 0.75f, 1.0f, "test");
        record.setBorderColor(70_000, 1.0f, 1.0f, 1.0f, 1.0f, "test");
        assertTrue(record.borderColor(huge, out));
        assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1.0f}, out);

        record.setBorderColor(0, 1.0f, 1.0f, 1.0f, 1.0f, "test");
        record.setBorderColor(-3, 1.0f, 1.0f, 1.0f, 1.0f, "test");
        assertFalse(record.borderColor(0, out), "no texture bound records nothing");
        assertFalse(record.borderColor(-3, out));

        record.forget(huge);
        assertFalse(record.borderColor(huge, out), "a recycled name must not inherit the colour");
        assertTrue(record.borderColor(70_000, out), "forget drops only that name's colour");
        assertArrayEquals(new float[] {1.0f, 1.0f, 1.0f, 1.0f}, out);
        record.forget(huge);
        assertFalse(record.borderColor(huge, out), "forgetting an absent name stays absent");
    }
}
