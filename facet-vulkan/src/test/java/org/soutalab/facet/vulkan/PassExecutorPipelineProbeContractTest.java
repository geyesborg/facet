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
 * The native-pass pipeline lookup's reusable-probe contract (#1822):
 * {@code ensurePipeline} runs once per registered pass recorded, so its cache lookup
 * re-sets one probe key instead of allocating a fresh key per call, hit included. The
 * probe is never stored - an insertion files its own key - so re-setting it for the
 * next pass cannot move an installed pipeline, and equality is still the record's
 * (pass name by value, both SPIR-V arrays by identity, format and depth form). The
 * key type is private, so the pins reach it reflectively; the production wiring is
 * the one {@code get} in {@code ensurePipeline}.
 */
class PassExecutorPipelineProbeContractTest {

    private static Class<?> keyClass() throws Exception {
        return Class.forName("org.soutalab.facet.vulkan.PassExecutor$PipelineKey");
    }

    private static Object storedKey(String name, byte[] vertex, byte[] fragment,
                                    int format, boolean depth) throws Exception {
        Constructor<?> ctor = keyClass().getDeclaredConstructor(
                String.class, byte[].class, byte[].class, int.class, boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(name, vertex, fragment, format, depth);
    }

    private static Object probe() throws Exception {
        Constructor<?> ctor = keyClass().getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    private static void set(Object probe, String name, byte[] vertex, byte[] fragment,
                            int format, boolean depth) throws Exception {
        Method set = keyClass().getDeclaredMethod(
                "set", String.class, byte[].class, byte[].class, int.class, boolean.class);
        set.setAccessible(true);
        set.invoke(probe, name, vertex, fragment, format, depth);
    }

    @Test
    void equalityIsTheRecordsNameByValueSpirvByIdentity() throws Exception {
        byte[] vertex = {1, 2, 3};
        byte[] fragment = {4, 5};
        Object a = storedKey("bloom", vertex, fragment, 44, false);
        Object b = storedKey(new String("bloom"), vertex, fragment, 44, false);

        assertEquals(a, b, "an equal name with the same arrays is the same key");
        assertEquals(a.hashCode(), b.hashCode(), "equal keys hash alike, as the record's did");
        assertNotEquals(a, storedKey("blur", vertex, fragment, 44, false),
                "the pass name is part of the key");
        assertNotEquals(a, storedKey("bloom", new byte[]{1, 2, 3}, fragment, 44, false),
                "equal-content vertex SPIR-V in a fresh array is a different key");
        assertNotEquals(a, storedKey("bloom", vertex, new byte[]{4, 5}, 44, false),
                "equal-content fragment SPIR-V in a fresh array is a different key");
        assertNotEquals(a, storedKey("bloom", vertex, fragment, 45, false),
                "the output format is part of the key");
        assertNotEquals(a, storedKey("bloom", vertex, fragment, 44, true),
                "the depth form is part of the key");
        assertNotEquals(a, "not a key");

        Map<Object, String> pipelines = new HashMap<>();
        pipelines.put(a, "pipeline");
        assertEquals("pipeline", pipelines.get(b), "an equal key hits, not only the identical one");
        assertNull(pipelines.get(storedKey("bloom", vertex, fragment, 44, true)));
    }

    @Test
    void resettingTheProbeAnswersHitsAndMissesWithoutMovingStoredEntries() throws Exception {
        byte[] vertexA = {1};
        byte[] fragmentA = {2};
        byte[] vertexB = {3};
        byte[] fragmentB = {4};
        Map<Object, String> pipelines = new HashMap<>();
        pipelines.put(storedKey("bloom", vertexA, fragmentA, 44, false), "first");
        pipelines.put(storedKey("blur", vertexB, fragmentB, 45, true), "second");

        Object probe = probe();
        set(probe, "bloom", vertexA, fragmentA, 44, false);
        assertEquals("first", pipelines.get(probe));
        set(probe, "bloom", vertexB, fragmentB, 44, false);
        assertNull(pipelines.get(probe), "name of one entry with bytecode of the other is a miss");
        set(probe, "blur", vertexB, fragmentB, 45, true);
        assertEquals("second", pipelines.get(probe));
        set(probe, "bloom", vertexA, fragmentA, 44, true);
        assertNull(pipelines.get(probe), "the depth form alone separates a miss");
        set(probe, "bloom", vertexA, fragmentA, 44, false);
        assertEquals("first", pipelines.get(probe),
                "the stored key still answers after the probe was re-set away and back");
        assertEquals(2, pipelines.size());
    }

    @Test
    void theLookupKeepsOneReusableProbeAndNeverStoresIt() throws Exception {
        Field probeField = null;
        for (Field field : PassExecutor.class.getDeclaredFields()) {
            if (field.getType() == keyClass()) {
                probeField = field;
            }
        }
        assertNotNull(probeField, "the pipeline lookup keeps one reusable probe key");
        assertTrue(java.lang.reflect.Modifier.isFinal(probeField.getModifiers()),
                "the probe instance is fixed for the life of the cache");

        byte[] vertex = {1};
        byte[] fragment = {2};
        Map<Object, String> pipelines = new HashMap<>();
        Object probe = probe();
        set(probe, "bloom", vertex, fragment, 44, false);
        assertNull(pipelines.get(probe), "a miss through the probe");
        // The insertion shape ensurePipeline uses on a miss: a dedicated stored key.
        pipelines.put(storedKey("bloom", vertex, fragment, 44, false), "pipeline");
        for (Object stored : pipelines.keySet()) {
            assertNotSame(probe, stored, "an insertion stores its own key, never the probe");
        }
        set(probe, "other", vertex, fragment, 44, false);
        set(probe, "bloom", vertex, fragment, 44, false);
        assertEquals("pipeline", pipelines.get(probe));
    }
}
