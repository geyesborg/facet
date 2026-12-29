package org.soutalab.facet.impl.render.entity;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A finite distance limit whose square overflows to +Infinity (above roughly
 * 1.34e154 blocks, e.g. a hand-edited {@code 1e200} in the settings file) is
 * the infinite limit in disguise: {@code allows} compares squared, so no
 * distance exceeds an infinite square, yet the limit reported itself as set
 * and {@code isCullingAnything()} kept the range mixin doing its per-entity
 * work for a table that could not cull. It folds to unset, like +Infinity
 * itself. The vertical axis compares unsquared, so a finite Y limit is exact
 * and stays as configured.
 */
class FacetRenderDistanceTableOverflowLimitContractTest {

    @Test
    void anOverflowingDefaultDistanceLimitMeansUnset() {
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, 1.0e200, -1.0, Map.of());

        assertFalse(table.defaultRule().hasDistanceLimit());
        assertFalse(table.isCullingAnything(),
                "a distance limit whose square is infinite culls nothing and must say so");
        assertNull(table.allows("minecraft:cow", 1.0e12, 0.0));
        assertTrue(table.summary().contains("default=-/-"), table.summary());
    }

    @Test
    void anOverflowingPerTypeDistanceLimitMeansUnsetButKeepsItsYLimit() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(1.0e200, 8.0));
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, -1.0, rules);

        assertFalse(table.ruleFor("minecraft:zombie").hasDistanceLimit());
        assertTrue(table.ruleFor("minecraft:zombie").hasYLimit());
        assertTrue(table.isCullingAnything(), "the surviving Y limit still culls");
        assertNull(table.allows("minecraft:zombie", 1.0e12, 4.0));
        assertFalse(table.allows("minecraft:zombie", 0.0, 9.0));
    }

    @Test
    void theLargestSquareableDistanceLimitStaysSetAndCulls() {
        double limit = Math.sqrt(Double.MAX_VALUE);
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, limit, -1.0, Map.of());

        assertTrue(table.defaultRule().hasDistanceLimit());
        assertEquals(limit, table.defaultRule().maxDistanceBlocks());
        assertTrue(table.isCullingAnything());
        assertFalse(table.allows("minecraft:cow", Double.POSITIVE_INFINITY, 0.0));
        assertNull(table.allows("minecraft:cow", 1.0e12, 0.0));
    }

    @Test
    void aHugeFiniteYLimitStaysAsConfigured() {
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, 1.0e200, Map.of());

        assertTrue(table.defaultRule().hasYLimit());
        assertEquals(1.0e200, table.defaultRule().maxYDifferenceBlocks());
        assertFalse(table.allows("minecraft:cow", 0.0, 1.0e201));
        assertNull(table.allows("minecraft:cow", 0.0, 1.0e6));
    }
}
