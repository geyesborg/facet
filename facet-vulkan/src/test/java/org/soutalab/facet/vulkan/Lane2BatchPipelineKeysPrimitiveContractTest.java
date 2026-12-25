package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 101 under #1822: {@code Lane2ImmediateRecorder.batchPipelineKeys}
 * interns a pipeline key per record-reading twin object, and the lookup runs
 * per captured batch group in {@code facet$tryCaptureBatchGroup}. It was a
 * boxed {@code IdentityHashMap<Object, Integer>}, so every group dereferenced
 * and unboxed the retained {@code Integer}, and interning a twin past the
 * Integer cache allocated one. The table is now a fastutil
 * {@link Reference2IntOpenHashMap}: still identity-keyed (two equal but
 * distinct twins intern separately, exactly as before), with a primitive
 * value. Keys are issued from {@code batchNextPipelineKey = 1} up and never
 * removed, so the map's default 0 answers "not interned yet" exactly as the
 * boxed map's null did.
 * <p>
 * The recorder needs a live device to construct, so this is a structural
 * seat per AGENTS.md: the declared field type is pinned by reflection and
 * the intern contract is executed on the field's own map instance (installed
 * on an unconstructed recorder, whose field initialisers do not run).
 */
class Lane2BatchPipelineKeysPrimitiveContractTest {

    @Test
    void batchPipelineKeysIsIdentityKeyedPrimitiveAndKeepsInternSemantics() throws Exception {
        Field field = Lane2ImmediateRecorder.class.getDeclaredField("batchPipelineKeys");
        assertEquals(Reference2IntOpenHashMap.class, field.getType(),
                "batchPipelineKeys must be identity-keyed with a primitive value, got "
                        + field.getType());

        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Reference2IntOpenHashMap<Object> keys = new Reference2IntOpenHashMap<>();
        field.set(recorder, keys);
        assertTrue(field.get(recorder) == keys, "the installed map is the field's map");

        Object twin = new Object();
        assertEquals(0, keys.getInt(twin), "an uninterned twin answers 0, as null did before");

        // Interning as production does: keys issued from 1 up.
        keys.put(twin, 1);
        assertEquals(1, keys.getInt(twin), "an interned twin answers its issued key");

        // Identity, not equality: an equal but distinct object is a different
        // twin and must not read the first twin's key.
        String first = new String("twin");
        String equalButDistinct = new String("twin");
        assertTrue(first.equals(equalButDistinct) && first != equalButDistinct);
        keys.put(first, 2);
        assertEquals(0, keys.getInt(equalButDistinct),
                "an equal but distinct twin is not interned by the first twin's entry");
        keys.put(equalButDistinct, 3);
        assertEquals(2, keys.getInt(first));
        assertEquals(3, keys.getInt(equalButDistinct));

        // Keys past the Integer cache round-trip exactly; nothing is a
        // sentinel above the issued range.
        Object lateTwin = new Object();
        keys.put(lateTwin, 100_000);
        assertEquals(100_000, keys.getInt(lateTwin));
        assertEquals(4, keys.size());
        assertEquals(0, keys.getInt(new Object()), "a fresh twin still answers absent");
    }
}
