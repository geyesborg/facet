package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The masked-clear dynamic pipeline lookup's reusable-probe contract (#1822):
 * {@code dynamicPipeline} runs once per masked clear recorded, so its cache lookup
 * re-sets one probe key instead of allocating a fresh key per call, hit included.
 * The probe is never stored - an insertion files its own key - so re-setting it for
 * the next clear cannot move an installed pipeline, and equality is still the
 * record's (colour format, attachment count, depth format, channel mask and active
 * slot, all by value). The key type is private, so the pins reach it reflectively;
 * the production wiring is the one {@code get} in {@code dynamicPipeline}.
 */
class MaskedClearDynamicProbeContractTest {

    private static Class<?> keyClass() throws Exception {
        return Class.forName("org.soutalab.facet.vulkan.MaskedClearDraw$DynamicKey");
    }

    private static Object storedKey(int colorFormat, int attachmentCount, int depthFormat,
                                    int channelMask, int activeSlot) throws Exception {
        Constructor<?> ctor = keyClass().getDeclaredConstructor(
                int.class, int.class, int.class, int.class, int.class);
        ctor.setAccessible(true);
        return ctor.newInstance(colorFormat, attachmentCount, depthFormat, channelMask, activeSlot);
    }

    private static Object probe() throws Exception {
        Constructor<?> ctor = keyClass().getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    private static void set(Object probe, int colorFormat, int attachmentCount, int depthFormat,
                            int channelMask, int activeSlot) throws Exception {
        Method set = keyClass().getDeclaredMethod(
                "set", int.class, int.class, int.class, int.class, int.class);
        set.setAccessible(true);
        set.invoke(probe, colorFormat, attachmentCount, depthFormat, channelMask, activeSlot);
    }

    @Test
    void equalityIsTheRecordsAllFiveFieldsByValue() throws Exception {
        Object a = storedKey(44, 2, 126, 0x1, 0);
        Object b = storedKey(44, 2, 126, 0x1, 0);

        assertEquals(a, b, "the same five values are the same key");
        assertEquals(a.hashCode(), b.hashCode(), "equal keys hash alike, as the record's did");
        assertNotEquals(a, storedKey(45, 2, 126, 0x1, 0), "the colour format is part of the key");
        assertNotEquals(a, storedKey(44, 3, 126, 0x1, 0), "the attachment count is part of the key");
        assertNotEquals(a, storedKey(44, 2, 0, 0x1, 0), "the depth format is part of the key");
        assertNotEquals(a, storedKey(44, 2, 126, 0x6, 0), "the channel mask is part of the key");
        assertNotEquals(a, storedKey(44, 2, 126, 0x1, -1), "the active slot is part of the key");
        assertNotEquals(a, "not a key");

        Map<Object, String> pipelines = new HashMap<>();
        pipelines.put(a, "pipeline");
        assertEquals("pipeline", pipelines.get(b), "an equal key hits, not only the identical one");
        assertNull(pipelines.get(storedKey(44, 2, 126, 0x1, 1)));
    }

    @Test
    void resettingTheProbeAnswersHitsAndMissesWithoutMovingStoredEntries() throws Exception {
        Map<Object, String> pipelines = new HashMap<>();
        pipelines.put(storedKey(44, 1, 0, 0x1, -1), "red only");
        pipelines.put(storedKey(44, 1, 0, 0x6, -1), "green and blue");

        Object probe = probe();
        set(probe, 44, 1, 0, 0x1, -1);
        assertEquals("red only", pipelines.get(probe));
        set(probe, 44, 1, 0, 0x6, -1);
        assertEquals("green and blue", pipelines.get(probe));
        set(probe, 44, 1, 0, 0x7, -1);
        assertNull(pipelines.get(probe), "a third channel mask is a miss");
        set(probe, 44, 1, 0, 0x1, 0);
        assertNull(pipelines.get(probe), "the active slot alone separates a miss");
        set(probe, 44, 1, 0, 0x1, -1);
        assertEquals("red only", pipelines.get(probe),
                "the stored key still answers after the probe was re-set away and back");
        assertEquals(2, pipelines.size());
    }

    @Test
    void theLookupKeepsOneReusableProbeAndNeverStoresIt() throws Exception {
        Field probeField = null;
        for (Field field : MaskedClearDraw.class.getDeclaredFields()) {
            if (field.getType() == keyClass()) {
                probeField = field;
            }
        }
        assertNotNull(probeField, "the dynamic pipeline lookup keeps one reusable probe key");
        assertTrue(java.lang.reflect.Modifier.isFinal(probeField.getModifiers()),
                "the probe instance is fixed for the life of the cache");

        Map<Object, String> pipelines = new HashMap<>();
        Object probe = probe();
        set(probe, 44, 2, 126, 0x1, 0);
        assertNull(pipelines.get(probe), "a miss through the probe");
        // The insertion shape dynamicPipeline uses on a miss: a dedicated stored key.
        pipelines.put(storedKey(44, 2, 126, 0x1, 0), "pipeline");
        for (Object stored : pipelines.keySet()) {
            assertNotSame(probe, stored, "an insertion stores its own key, never the probe");
        }
        set(probe, 45, 2, 126, 0x1, 0);
        set(probe, 44, 2, 126, 0x1, 0);
        assertEquals("pipeline", pipelines.get(probe));
    }
}
