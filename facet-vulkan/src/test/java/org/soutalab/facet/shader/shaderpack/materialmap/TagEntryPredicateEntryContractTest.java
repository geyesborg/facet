package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class TagEntryPredicateEntryContractTest {
    @Test
    void nullPredicateKeyIsRefusedAtConstruction() {
        Map<String, String> predicates = new LinkedHashMap<>();
        predicates.put(null, "y");

        assertThrows(IllegalArgumentException.class,
            () -> new TagEntry(new NamespacedId("forge", "logs"), predicates));
    }

    @Test
    void nullPredicateValueIsRefusedAtConstruction() {
        Map<String, String> predicates = new LinkedHashMap<>();
        predicates.put("axis", null);

        assertThrows(IllegalArgumentException.class,
            () -> new TagEntry(new NamespacedId("forge", "logs"), predicates));
    }

    @Test
    void emptyPredicateKeyOrValueIsRefusedAtConstruction() {
        assertThrows(IllegalArgumentException.class,
            () -> new TagEntry(new NamespacedId("forge", "logs"), Map.of("", "y")));
        assertThrows(IllegalArgumentException.class,
            () -> new TagEntry(new NamespacedId("forge", "logs"), Map.of("axis", "")));
    }

    @Test
    void wellFormedAndNullTablesAnswerAsBefore() {
        TagEntry entry = new TagEntry(new NamespacedId("forge", "logs"),
            Map.of("axis", "y", "waterlogged", "false"));

        assertEquals(Map.of("axis", "y", "waterlogged", "false"), entry.propertyPredicates());
        assertNull(new TagEntry(new NamespacedId("minecraft", "leaves"), null)
            .propertyPredicates());
        assertEquals(Map.of("axis", "y"),
            TagEntry.parse("%forge:logs:axis=y").propertyPredicates());
    }
}
