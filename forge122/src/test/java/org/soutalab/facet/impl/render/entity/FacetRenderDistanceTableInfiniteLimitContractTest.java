package org.soutalab.facet.impl.render.entity;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A non-finite limit means unset, +Infinity like NaN. An infinite limit never
 * rejects (no finite distance exceeds it) yet reported itself as a limit, so
 * {@code isCullingAnything()} stayed true and the range mixin did its
 * per-entity work for a table that could not cull. A hand-edited config value
 * such as {@code 1e999} parses to +Infinity, so this is reachable from disk.
 */
class FacetRenderDistanceTableInfiniteLimitContractTest {

    @Test
    void infiniteLimitsMeanUnsetEverywhere() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie",
                new FacetRenderDistanceTable.Rule(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY));
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, rules);

        assertFalse(table.defaultRule().hasDistanceLimit());
        assertFalse(table.defaultRule().hasYLimit());
        assertFalse(table.ruleFor("minecraft:zombie").hasDistanceLimit());
        assertFalse(table.ruleFor("minecraft:zombie").hasYLimit());
        // A named rule still counts as configured for isCullingAnything even
        // with both limits unset (existing rule-presence semantics); the
        // default-only case below is where infinite kept the mixin hot.
        assertNull(table.allows("minecraft:zombie", 1.0e12, 1.0e6));
        assertNull(table.allows("minecraft:cow", 1.0e12, 1.0e6));
        assertTrue(table.summary().contains("default=-/-"), table.summary());
    }

    @Test
    void anInfiniteDefaultAloneDoesNotClaimToCull() {
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Map.of());

        assertFalse(table.isCullingAnything(),
                "an infinite default limit culls nothing and must say so, "
                        + "or the range mixin does its per-entity work forever");
        assertNull(table.allows("minecraft:cow", 1.0e12, 1.0e6));
    }

    @Test
    void finiteLimitsStillCullAndNegativeInfinityStaysUnset() {
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, 48.0, Double.NEGATIVE_INFINITY, Map.of());

        assertEquals(48.0, table.defaultRule().maxDistanceBlocks());
        assertFalse(table.defaultRule().hasYLimit());
        assertTrue(table.isCullingAnything());
        assertFalse(table.allows("minecraft:cow", 50.0 * 50.0, 0.0));
        assertNull(table.allows("minecraft:cow", 40.0 * 40.0, 1.0e6));
    }
}
