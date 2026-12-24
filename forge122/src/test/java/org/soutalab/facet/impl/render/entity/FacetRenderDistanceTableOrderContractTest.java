package org.soutalab.facet.impl.render.entity;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code rules()} promises "a copy of the configured rules, keyed by type key, ordered as
 * configured", and the producer ({@code FacetRenderSettings.apply}) builds its map in config
 * order for exactly that. The table stored the copy in a {@code HashMap}, so the order that
 * came back was hash-bucket order, not the order the user configured.
 */
class FacetRenderDistanceTableOrderContractTest {

    private static Map<String, FacetRenderDistanceTable.Rule> configured(String... keys) {
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        for (int i = 0; i < keys.length; i++) {
            rules.put(keys[i], new FacetRenderDistanceTable.Rule(16.0 + i, -1.0));
        }
        return rules;
    }

    @Test
    void rulesComeBackInTheOrderTheyWereConfigured() {
        String[] keys = {
                "minecraft:zombie", "minecraft:cow", "minecraft:item_frame",
                "minecraft:item", "minecraft:armor_stand", "minecraft:villager",
                "minecraft:creeper", "minecraft:skeleton", "minecraft:spider",
                "minecraft:enderman", "minecraft:boat", "minecraft:minecart",
        };
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, -1.0, configured(keys));

        assertEquals(List.of(keys), new ArrayList<>(table.rules().keySet()));
        // The answers are the configured ones, key by key.
        for (int i = 0; i < keys.length; i++) {
            assertEquals(16.0 + i, table.rules().get(keys[i]).maxDistanceBlocks());
            assertFalse(table.allows(keys[i], 1.0e9, 0.0));
            assertNull(table.allows(keys[i], 1.0, 0.0));
        }
    }

    @Test
    void reconfiguringReplacesTheOrderWholesaleAndSkippedEntriesNeverAppear() {
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, -1.0,
                configured("minecraft:zombie", "minecraft:cow", "minecraft:item"));

        Map<String, FacetRenderDistanceTable.Rule> next = new LinkedHashMap<>();
        next.put("minecraft:item", new FacetRenderDistanceTable.Rule(8.0, -1.0));
        next.put("", new FacetRenderDistanceTable.Rule(8.0, -1.0));
        next.put("minecraft:zombie", new FacetRenderDistanceTable.Rule(24.0, -1.0));
        next.put("minecraft:cow", null);
        table.configure(true, -1.0, -1.0, next);

        assertEquals(List.of("minecraft:item", "minecraft:zombie"),
                new ArrayList<>(table.rules().keySet()));
        assertEquals(24.0, table.ruleFor("minecraft:zombie").maxDistanceBlocks());
        assertNull(table.ruleFor("minecraft:cow"));
    }

    @Test
    void theReturnedCopyIsStillACopy() {
        FacetRenderDistanceTable table = new FacetRenderDistanceTable();
        table.configure(true, -1.0, -1.0,
                configured("minecraft:zombie", "minecraft:cow"));

        Map<String, FacetRenderDistanceTable.Rule> copy = table.rules();
        copy.clear();
        copy.put("minecraft:creeper", new FacetRenderDistanceTable.Rule(1.0, -1.0));

        assertEquals(List.of("minecraft:zombie", "minecraft:cow"),
                new ArrayList<>(table.rules().keySet()));
        assertNull(table.ruleFor("minecraft:creeper"));
    }
}
