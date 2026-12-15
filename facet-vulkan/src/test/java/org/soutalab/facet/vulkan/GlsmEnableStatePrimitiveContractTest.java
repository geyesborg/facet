package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.lang.reflect.Field;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * perfnext11: {@link GlsmEnableState}'s indexed override maps were boxed
 * ({@code Map<Integer, Set<Integer>>} backed by {@code HashMap}/{@code HashSet}),
 * so indexed enable/disable/query and scalar drops with active exceptions boxed
 * capability and index ints. They are now fastutil primitive collections
 * ({@code Int2ObjectOpenHashMap<IntOpenHashSet>}).
 * <p>
 * This contract pins the primitive field and value types as well as the
 * semantics around capability key 0, stored index 0, absent-map fallback to the
 * scalar broadcast, and version bumps.
 */
class GlsmEnableStatePrimitiveContractTest {

    private static final int CAP_ZERO = 0;
    private static final int CAP_HIGH = 0xFF21;
    private static final int[] USED_CAPS = {CAP_ZERO, CAP_HIGH};

    private static Object fieldOf(String name) throws Exception {
        Field field = GlsmEnableState.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(GlsmEnableState.current());
    }

    @AfterEach
    void resetUsedCapabilities() {
        GlsmEnableState owner = GlsmEnableState.current();
        for (int cap : USED_CAPS) {
            owner.set(cap, false);
        }
    }

    @Test
    void indexedMapsAndInnerSetsAreFastutilPrimitives() throws Exception {
        Object onMap = fieldOf("indexedEnabled");
        Object offMap = fieldOf("indexedDisabled");
        assertTrue(onMap instanceof Int2ObjectOpenHashMap);
        assertTrue(offMap instanceof Int2ObjectOpenHashMap);

        GlsmEnableState owner = GlsmEnableState.current();
        owner.setIndexed(CAP_HIGH, 3, true);
        Object onSet = ((Int2ObjectOpenHashMap<?>) onMap).get(CAP_HIGH);
        Object offSet = ((Int2ObjectOpenHashMap<?>) offMap).get(CAP_HIGH);
        assertNotNull(onSet);
        assertNotNull(offSet);
        assertTrue(onSet instanceof IntOpenHashSet);
        assertTrue(offSet instanceof IntOpenHashSet);
    }

    @Test
    void capabilityZeroAndIndexZeroPreserveSemanticsAndVersionBumps() {
        GlsmEnableState owner = GlsmEnableState.current();
        owner.set(CAP_ZERO, false);

        assertFalse(owner.enabled(CAP_ZERO));
        assertFalse(owner.enabledIndexed(CAP_ZERO, 0));
        assertFalse(owner.enabledIndexed(CAP_ZERO, 1));

        long v0 = owner.version();
        owner.setIndexed(CAP_ZERO, 0, true);
        long v1 = owner.version();
        assertTrue(v1 > v0, "enabling index 0 on capability 0 bumps version");
        assertTrue(owner.enabled(CAP_ZERO), "index 0 mirrors scalar seat");
        assertTrue(owner.enabledIndexed(CAP_ZERO, 0));
        assertFalse(owner.enabledIndexed(CAP_ZERO, 1), "non-zero index keeps scalar broadcast");

        owner.setIndexed(CAP_ZERO, 0, true);
        assertEquals(v1, owner.version(), "repeating index 0 write does not bump version");

        owner.setIndexed(CAP_ZERO, 1, true);
        long v2 = owner.version();
        assertTrue(v2 > v1);
        assertTrue(owner.enabledIndexed(CAP_ZERO, 1));

        owner.setIndexed(CAP_ZERO, 1, false);
        long v3 = owner.version();
        assertTrue(v3 > v2);
        assertFalse(owner.enabledIndexed(CAP_ZERO, 1));

        owner.set(CAP_ZERO, true);
        long v4 = owner.version();
        assertTrue(v4 > v3, "scalar broadcast drops indexed exceptions and bumps version");
        assertTrue(owner.enabledIndexed(CAP_ZERO, 0));
        assertTrue(owner.enabledIndexed(CAP_ZERO, 1));
        assertTrue(owner.enabledIndexed(CAP_ZERO, 256));
    }

    @Test
    void absentCapabilityFallsBackToBroadcastAndScalarSetDropsExceptions() {
        GlsmEnableState owner = GlsmEnableState.current();
        owner.set(CAP_HIGH, true);

        assertTrue(owner.enabledIndexed(CAP_HIGH, 1));
        assertTrue(owner.enabledIndexed(CAP_HIGH, 512));

        owner.setIndexed(CAP_HIGH, 512, false);
        assertFalse(owner.enabledIndexed(CAP_HIGH, 512));
        assertTrue(owner.enabledIndexed(CAP_HIGH, 513));

        long beforeDrop = owner.version();
        owner.set(CAP_HIGH, true);
        assertTrue(owner.version() > beforeDrop, "dropping non-empty indexed exception bumps version");
        assertTrue(owner.enabledIndexed(CAP_HIGH, 512), "absent after drop falls back to broadcast");

        long afterDrop = owner.version();
        owner.set(CAP_HIGH, true);
        assertEquals(afterDrop, owner.version(), "no-op scalar set with no exceptions leaves version unchanged");
    }
}
