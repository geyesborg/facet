package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for the immediate families' primitive branch-key caches (#1822 seat 99).
 * <p>
 * Every prepare resolved its record-reading pipeline through a boxed
 * {@code ConcurrentHashMap<Long, ?>} get in {@code ImmediateRecordsPipelines.facet$cachedPipeline},
 * allocating a {@code Long} per lookup for branch keys outside the cache. The twelve
 * branch-keyed family caches now key primitively through an immutable snapshot table probed
 * lock-free (the prewarm compiler thread puts while the render thread gets; writers rebuild
 * the snapshot on the cold creation path). These tests pin the
 * exact meaning the boxed concurrent map gave: a miss answers null, a null pipeline is
 * refused, a racing second creation for one key replaces the first, extreme branch keys stay
 * distinct, census snapshots do not drain, teardown drain empties exactly once, and
 * concurrent puts/gets lose nothing. The identity-keyed bindless array-twin caches are
 * deliberately untouched.
 */
class ImmediateRecordsPipelinesBranchCacheContractTest {

    private static Class<?> branchCacheType() throws Exception {
        for (Class<?> nested : ImmediateRecordsPipelines.class.getDeclaredClasses()) {
            if (nested.getSimpleName().equals("BranchCache")) {
                return nested;
            }
        }
        throw new AssertionError("BranchCache nested type missing");
    }

    private static Object newCache() throws Exception {
        Constructor<?> ctor = branchCacheType().getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    private static Object call(Object cache, String name, Class<?>[] types, Object... args)
            throws Exception {
        Method method = branchCacheType().getDeclaredMethod(name, types);
        method.setAccessible(true);
        try {
            return method.invoke(cache, args);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw failure;
        }
    }

    private static Object get(Object cache, long branchKey) throws Exception {
        return call(cache, "get", new Class<?>[] {long.class}, branchKey);
    }

    private static void put(Object cache, long branchKey, Object pipeline) throws Exception {
        call(cache, "put", new Class<?>[] {long.class, Object.class}, branchKey, pipeline);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> valuesSnapshot(Object cache) throws Exception {
        return (List<Object>) call(cache, "valuesSnapshot", new Class<?>[0]);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> drain(Object cache) throws Exception {
        return (List<Object>) call(cache, "drain", new Class<?>[0]);
    }

    @Test
    void branchCachesArePrimitiveAndArrayTwinCachesUntouched() throws Exception {
        int branchCaches = 0;
        int arrayTwinCaches = 0;
        for (Field field : ImmediateRecordsPipelines.class.getDeclaredFields()) {
            if (field.getType() == branchCacheType()) {
                branchCaches++;
            } else if (field.getType() == ConcurrentHashMap.class) {
                arrayTwinCaches++;
                assertTrue(field.getName().contains("ArrayPipelines"), field.getName());
            }
        }
        assertEquals(12, branchCaches);
        assertEquals(4, arrayTwinCaches);
        Field table = branchCacheType().getDeclaredField("snapshot");
        assertEquals("Snapshot", table.getType().getSimpleName());
        assertTrue(java.lang.reflect.Modifier.isVolatile(table.getModifiers()),
                "the snapshot generation is published through a volatile field");
    }

    @Test
    void missNullRefusalReplaceAndExtremeKeysMatchTheBoxedMap() throws Exception {
        Object cache = newCache();
        Object first = new Object();
        Object second = new Object();
        assertNull(get(cache, 123456789L));
        assertThrows(NullPointerException.class, () -> put(cache, 1L, null));
        assertNull(get(cache, 1L));

        long[] keys = {Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE, 0x123456789abcdefL};
        Object[] pipelines = new Object[keys.length];
        for (int i = 0; i < keys.length; i++) {
            pipelines[i] = new Object();
            put(cache, keys[i], pipelines[i]);
        }
        for (int i = 0; i < keys.length; i++) {
            assertSame(pipelines[i], get(cache, keys[i]));
        }
        // A racing second creation for one key replaces the first, as the
        // concurrent map's put did.
        put(cache, 0L, first);
        put(cache, 0L, second);
        assertSame(second, get(cache, 0L));
        assertEquals(keys.length, valuesSnapshot(cache).size());
    }

    @Test
    void snapshotDoesNotDrainAndDrainEmptiesExactlyOnce() throws Exception {
        Object cache = newCache();
        Set<Object> held = new HashSet<>();
        for (long key = 0; key < 64; key++) {
            Object pipeline = new Object();
            held.add(pipeline);
            put(cache, key * 0x9E3779B97F4A7C15L, pipeline);
        }
        assertEquals(held, new HashSet<>(valuesSnapshot(cache)));
        assertEquals(held, new HashSet<>(valuesSnapshot(cache)));
        assertEquals(held, new HashSet<>(drain(cache)));
        assertTrue(drain(cache).isEmpty());
        assertNull(get(cache, 0L));
    }

    @Test
    void snapshotGenerationIsWholeAndPutAfterDrainLands() throws Exception {
        Object cache = newCache();
        Object first = new Object();
        Object second = new Object();
        put(cache, 7L, first);
        List<Object> generation = valuesSnapshot(cache);
        put(cache, 7L, second);
        assertEquals(List.of(first), generation, "an earlier census keeps its generation");
        assertSame(second, get(cache, 7L));
        assertEquals(List.of(second), drain(cache));
        assertNull(get(cache, 7L));
        put(cache, 7L, first);
        assertSame(first, get(cache, 7L), "a put after teardown drain lands in the fresh cache");
    }

    @Test
    void concurrentPutsAndGetsLoseNothing() throws Exception {
        Object cache = newCache();
        int threads = 4;
        int perThread = 512;
        Object[][] pipelines = new Object[threads][perThread];
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            int thread = t;
            workers[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < perThread; i++) {
                        pipelines[thread][i] = new Object();
                        put(cache, thread * 100000L + i, pipelines[thread][i]);
                        assertSame(pipelines[thread][i], get(cache, thread * 100000L + i));
                    }
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
            });
        }
        for (Thread worker : workers) {
            worker.start();
        }
        for (Thread worker : workers) {
            worker.join();
        }
        assertEquals(threads * perThread, valuesSnapshot(cache).size());
        for (int t = 0; t < threads; t++) {
            for (int i = 0; i < perThread; i++) {
                assertSame(pipelines[t][i], get(cache, t * 100000L + i));
            }
        }
    }
}
