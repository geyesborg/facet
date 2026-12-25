package org.soutalab.facet.impl.render.entity;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A per-type rule whose limits both sanitise to unset (NaN, negative, or a
 * config value like 1e999 that parses to +Infinity) cannot cull anything, so
 * it must not make {@code isCullingAnything()} true: that answer is the gate
 * the entity range mixin checks before doing its per-entity work. The rule
 * itself stays in the table, because an explicit unset rule exempts its
 * type from the default rule in {@code allows}.
 */
class FacetRenderDistanceTableUnsetRuleContractTest {

    @Test
    void anUnsetOnlyPerTypeRuleDoesNotMakeTheTableCull() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(Double.NaN, -5.0));
        rules.put("minecraft:cow", new FacetRenderDistanceTable.Rule(Double.POSITIVE_INFINITY, -1.0));
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, -1.0, rules);

        assertFalse(table.isCullingAnything(),
                "no rule carries a limit, so the mixin gate must stay closed");
        assertNull(table.allows("minecraft:zombie", 1.0e9, 1.0e9));
        assertEquals(2, table.ruleCount(), "the unset rules stay configured");
    }

    @Test
    void anExplicitUnsetRuleStillExemptsItsTypeFromTheDefault() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(-1.0, -1.0));
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, 16.0, -1.0, rules);

        assertTrue(table.isCullingAnything(), "the default rule still culls unlisted types");
        assertNull(table.allows("minecraft:zombie", 1.0e9, 0.0),
                "the explicit unset rule shields its type from the default");
        assertFalse(table.allows("minecraft:cow", 1.0e9, 0.0));
    }

    @Test
    void aLimitedRuleAmongUnsetOnesStillCulls() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(Double.NaN, -1.0));
        rules.put("minecraft:item", new FacetRenderDistanceTable.Rule(-1.0, 4.0));
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, -1.0, rules);

        assertTrue(table.isCullingAnything());
        assertFalse(table.allows("minecraft:item", 0.0, 8.0));
        assertNull(table.allows("minecraft:zombie", 1.0e9, 1.0e9));
    }

    @Test
    void reconfiguringAwayTheLastLimitedRuleClosesTheGateAgain() {
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, -1.0,
                Map.of("minecraft:zombie", new FacetRenderDistanceTable.Rule(8.0, -1.0)));
        assertTrue(table.isCullingAnything());

        table.configure(true, -1.0, -1.0,
                Map.of("minecraft:zombie", new FacetRenderDistanceTable.Rule(Double.NaN, -1.0)));
        assertFalse(table.isCullingAnything(), "the culling flag must not go stale across configure");

        table.configure(true, -1.0, -1.0, null);
        assertFalse(table.isCullingAnything());
        assertEquals(0, table.ruleCount());
    }
}
