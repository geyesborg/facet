package org.soutalab.facet.impl.render.entity;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The per-type entity distance table's decisions (issue #429 section 13). The contract that matters is the
 * direction of every answer: the table may only ever reject, never admit something vanilla would have
 * dropped, and an unconfigured table must be invisible.
 */
class FacetRenderDistanceTableTest {

    private static FacetRenderDistanceTable table() {
        return new FacetRenderDistanceTable();
    }

    @Test
    void anUnconfiguredTableNeverDecides() {
        FacetRenderDistanceTable table = table();
        table.configure(true, -1.0, -1.0, Map.of());

        assertNull(table.allows("minecraft:zombie", 1000.0 * 1000.0, 0.0));
        assertFalse(table.isCullingAnything());
        assertEquals(1, table.summary().contains("droppedByDistance=0") ? 1 : 0);
    }

    @Test
    void aNamedTypeBeyondItsDistanceIsRejectedAndNothingElseIs() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(32.0, -1.0));
        FacetRenderDistanceTable table = table();
        table.configure(true, -1.0, -1.0, rules);

        assertNull(table.allows("minecraft:zombie", 31.0 * 31.0, 0.0), "inside the rule's range the vanilla test decides");
        assertFalse(table.allows("minecraft:zombie", 33.0 * 33.0, 0.0), "beyond 32 blocks the rule drops the entity");
        assertNull(table.allows("minecraft:cow", 500.0 * 500.0, 0.0), "an unlisted type keeps the vanilla range");

        assertTrue(table.summary().contains("droppedByDistance=1"));
        assertTrue(table.isCullingAnything());
    }

    @Test
    void theVerticalLimitDropsBelowOrAboveTheViewer() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(64.0, 8.0));
        FacetRenderDistanceTable table = table();
        table.configure(true, -1.0, -1.0, rules);

        assertNull(table.allows("minecraft:zombie", 4.0, 7.9));
        assertFalse(table.allows("minecraft:zombie", 4.0, 8.5), "a vertically distant entity is dropped");
        assertTrue(table.summary().contains("droppedByY=1"));
    }

    @Test
    void theElementsToggleDropsEveryEntityWhateverTheRules() {
        FacetRenderDistanceTable table = table();
        table.configure(false, -1.0, -1.0, Map.of());

        assertFalse(table.allows("minecraft:cow", 1.0, 0.0));
        assertEquals(0, table.ruleCount());
        assertTrue(table.isCullingAnything());
    }

    @Test
    void theDefaultRuleAppliesToUnlistedTypesAndStillOnlyRejects() {
        FacetRenderDistanceTable table = table();
        table.configure(true, 48.0, -1.0, Map.of());

        assertNull(table.allows("minecraft:cow", 40.0 * 40.0, 0.0));
        assertFalse(table.allows("minecraft:cow", 50.0 * 50.0, 0.0));
        assertTrue(table.summary().contains("toVanilla="));
    }

    @Test
    void aNullTypeKeyFallsBackToTheDefaultRuleInsteadOfThrowing() {
        FacetRenderDistanceTable table = table();
        table.configure(true, 16.0, -1.0, Map.of());

        assertNull(table.allows(null, 4.0, 0.0));
        assertFalse(table.allows(null, 400.0, 0.0));
    }

    @Test
    void aRuleLooksUpItsOwnTypeAndReportsItsShape() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:item", new FacetRenderDistanceTable.Rule(32.0, 4.0));
        FacetRenderDistanceTable table = table();
        table.configure(true, -1.0, -1.0, rules);

        FacetRenderDistanceTable.Rule rule = table.ruleFor("minecraft:item");
        assertNotNull(rule);
        assertTrue(rule.hasDistanceLimit());
        assertTrue(rule.hasYLimit());
        assertEquals(32.0, rule.maxDistanceBlocks());
        assertEquals(1, table.ruleCount());
        assertNull(table.ruleFor("minecraft:cow"));
        assertEquals(Map.of("minecraft:item", rule), table.rules());
    }

    @Test
    void negativeAndNaNConfigurationValuesMeanUnset() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(Double.NaN, -5.0));
        FacetRenderDistanceTable table = table();
        table.configure(true, Double.NaN, -1.0, rules);

        assertNull(table.allows("minecraft:zombie", 1.0e9, 1.0e9));
        assertFalse(table.defaultRule().hasDistanceLimit());
    }

    @Test
    void resetCountersClearsTheWindowNotTheRules() {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        rules.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(8.0, -1.0));
        FacetRenderDistanceTable table = table();
        table.configure(true, -1.0, -1.0, rules);
        assertFalse(table.allows("minecraft:zombie", 100.0, 0.0));

        table.resetCounters();

        assertTrue(table.summary().contains("evaluated=0"));
        assertFalse(table.allows("minecraft:zombie", 100.0, 0.0), "the rule survives");
    }
}
