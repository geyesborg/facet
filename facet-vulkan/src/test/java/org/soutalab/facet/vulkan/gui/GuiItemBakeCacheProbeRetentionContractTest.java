package org.soutalab.facet.vulkan.gui;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A reusable lookup probe must not retain the last-asked model. In
 * {@link GuiItemBakeCache#lookup} the probe's work ends at the map get - an
 * insertion stores its own fresh key - so the probe is cleared there, the rule
 * {@code RandomEntityCache} already states ("Do not retain the last-asked
 * texture through the probe"). Retained, the model outlived eviction and
 * {@link GuiItemBakeCache#invalidateAll()}: a resource reload drops every
 * cell, but the probe kept the old pack's model alive until the next GUI item
 * lookup.
 */
class GuiItemBakeCacheProbeRetentionContractTest {

    @Test
    void probeRetainsNoModelAfterMissRebakeHitBypassOrInvalidateAll() throws Exception {
        GuiItemBakeCache cache = new GuiItemBakeCache(4, 4);
        GuiItemBakeCache.LookupResult out = new GuiItemBakeCache.LookupResult();
        Object model = new Object();
        Object other = new Object();

        cache.lookup(model, -1, 0, 2, 100, 1L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
        assertProbeClear(cache, "after a miss");

        cache.lookup(model, -1, 0, 2, 100, 2L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_PHASE_REBAKE, out.outcome,
                "the stored entry still answers after the probe was cleared");
        assertProbeClear(cache, "after a rebake");

        cache.commitBaked(out.slotIndex);
        cache.lookup(model, -1, 0, 2, 100, 3L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.HIT, out.outcome);
        assertProbeClear(cache, "after a hit");

        cache.lookup(other, -1, 0, 2, 100, 4L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome);
        cache.lookup(model, -1, 0, 2, 100, 5L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.HIT, out.outcome,
                "interleaving another model does not move the first stored entry");
        assertProbeClear(cache, "after interleaved asks");

        cache.lookup(null, -1, 0, 2, 100, 6L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.BYPASS, out.outcome);
        cache.lookup(model, -1, 0, 0, 100, 7L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.BYPASS, out.outcome);
        assertProbeClear(cache, "after bypasses");

        cache.invalidateAll();
        assertProbeClear(cache, "after invalidateAll");
        cache.lookup(model, -1, 0, 2, 100, 8L, out);
        assertEquals(GuiItemBakeCache.LookupOutcome.MISS_NEW_CELL, out.outcome,
                "invalidateAll still drops the stored entry");
        assertProbeClear(cache, "after the post-invalidate miss");
    }

    private static void assertProbeClear(GuiItemBakeCache cache, String when) throws Exception {
        Field probeField = GuiItemBakeCache.class.getDeclaredField("probe");
        probeField.setAccessible(true);
        Object probe = probeField.get(cache);
        Field modelField = probe.getClass().getDeclaredField("model");
        modelField.setAccessible(true);
        assertNull(modelField.get(probe), "probe retains no model " + when);
    }
}
