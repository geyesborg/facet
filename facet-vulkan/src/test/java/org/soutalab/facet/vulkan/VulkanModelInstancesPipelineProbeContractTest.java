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
 * The model pipeline lookup's reusable-probe contract (#1822): {@code pipelineFor} runs
 * once per model run opened, so its cache lookup re-sets one probe key instead of
 * allocating a fresh key per call, hit included. The probe is never stored - an
 * insertion files its own key - so re-setting it for the next run cannot move an
 * installed pipeline, and equality is still the record's (state key and target key,
 * both by value). The key type is private, so the pins reach it reflectively; the
 * production wiring is the one {@code get} in {@code pipelineFor}.
 */
class VulkanModelInstancesPipelineProbeContractTest {

    private static Class<?> keyClass() throws Exception {
        return Class.forName("org.soutalab.facet.vulkan.VulkanModelInstances$PipelineKey");
    }

    private static Object storedKey(long stateKey, long targetKey) throws Exception {
        Constructor<?> ctor = keyClass().getDeclaredConstructor(long.class, long.class);
        ctor.setAccessible(true);
        return ctor.newInstance(stateKey, targetKey);
    }

    private static Object probe() throws Exception {
        Constructor<?> ctor = keyClass().getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    private static void set(Object probe, long stateKey, long targetKey) throws Exception {
        Method set = keyClass().getDeclaredMethod("set", long.class, long.class);
        set.setAccessible(true);
        set.invoke(probe, stateKey, targetKey);
    }

    @Test
    void equalStateAndTargetKeysAreTheSameCacheKey() throws Exception {
        Object a = storedKey(0x1234_5678_9ABC_DEF0L, 42L);
        Object b = storedKey(0x1234_5678_9ABC_DEF0L, 42L);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode(), "equal keys hash alike, as the record's did");
        assertNotEquals(a, storedKey(0x1234_5678_9ABC_DEF1L, 42L), "the state key is part of the key");
        assertNotEquals(a, storedKey(0x1234_5678_9ABC_DEF0L, 43L), "the target key is part of the key");
        assertNotEquals(a, "not a key");

        Map<Object, String> pipelines = new HashMap<>();
        pipelines.put(a, "pipeline");
        assertEquals("pipeline", pipelines.get(b), "an equal key hits, not only the identical one");
        assertNull(pipelines.get(storedKey(0x1234_5678_9ABC_DEF0L, 43L)));
    }

    @Test
    void resettingTheProbeAnswersHitsAndMissesWithoutMovingStoredEntries() throws Exception {
        Map<Object, String> pipelines = new HashMap<>();
        pipelines.put(storedKey(11L, 22L), "first");
        pipelines.put(storedKey(33L, 44L), "second");

        Object probe = probe();
        set(probe, 11L, 22L);
        assertEquals("first", pipelines.get(probe));
        set(probe, 11L, 44L);
        assertNull(pipelines.get(probe), "state of one entry with target of the other is a miss");
        set(probe, 33L, 44L);
        assertEquals("second", pipelines.get(probe));
        set(probe, 55L, 66L);
        assertNull(pipelines.get(probe));
        set(probe, 11L, 22L);
        assertEquals("first", pipelines.get(probe),
                "the stored key still answers after the probe was re-set away and back");
        assertEquals(2, pipelines.size());
    }

    @Test
    void theLookupKeepsOneReusableProbeAndNeverStoresIt() throws Exception {
        Field probeField = null;
        for (Field field : VulkanModelInstances.class.getDeclaredFields()) {
            if (field.getType() == keyClass()) {
                probeField = field;
            }
        }
        assertNotNull(probeField, "the pipeline lookup keeps one reusable probe key");
        assertTrue(java.lang.reflect.Modifier.isFinal(probeField.getModifiers()),
                "the probe instance is fixed for the life of the cache");

        Map<Object, String> pipelines = new HashMap<>();
        Object probe = probe();
        set(probe, 11L, 22L);
        assertNull(pipelines.get(probe), "a miss through the probe");
        // The insertion shape pipelineFor uses on a miss: a dedicated stored key.
        pipelines.put(storedKey(11L, 22L), "pipeline");
        for (Object stored : pipelines.keySet()) {
            assertNotSame(probe, stored, "an insertion stores its own key, never the probe");
        }
        set(probe, 99L, 99L);
        set(probe, 11L, 22L);
        assertEquals("pipeline", pipelines.get(probe));
    }
}
