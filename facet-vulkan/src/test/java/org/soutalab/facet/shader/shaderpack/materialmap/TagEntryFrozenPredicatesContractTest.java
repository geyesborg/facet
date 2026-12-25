package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class TagEntryFrozenPredicatesContractTest {
    @Test
    void producerMutationDoesNotMoveAnInstalledTag() {
        Map<String, String> predicates = new LinkedHashMap<>();
        predicates.put("axis", "y");
        predicates.put("waterlogged", "false");
        TagEntry entry = new TagEntry(new NamespacedId("forge", "logs"), predicates);

        predicates.put("axis", "x");
        predicates.remove("waterlogged");
        predicates.put("half", "top");

        assertEquals(Map.of("axis", "y", "waterlogged", "false"), entry.propertyPredicates());
        assertEquals(List.of("axis", "waterlogged"), List.copyOf(entry.propertyPredicates().keySet()));
        assertThrows(UnsupportedOperationException.class, () -> entry.propertyPredicates().put("half", "top"));
    }

    @Test
    void accessorHandsOutAFrozenTable() {
        TagEntry entry = new TagEntry(new NamespacedId("forge", "logs"), Map.of("axis", "y"));

        assertThrows(UnsupportedOperationException.class, () -> entry.propertyPredicates().put("axis", "x"));
        assertThrows(UnsupportedOperationException.class, () -> entry.propertyPredicates().remove("axis"));
        assertThrows(UnsupportedOperationException.class, () -> entry.propertyPredicates().clear());
        assertEquals(Map.of("axis", "y"), entry.propertyPredicates());
    }

    @Test
    void parsedPredicatesAreFrozenToo() {
        TagEntry entry = TagEntry.parse("%forge:logs:axis=y:waterlogged=false");

        assertEquals(Map.of("axis", "y", "waterlogged", "false"), entry.propertyPredicates());
        assertThrows(UnsupportedOperationException.class, () -> entry.propertyPredicates().put("half", "top"));
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"),
            Map.of("axis", "y", "waterlogged", "false")), entry);
    }

    @Test
    void emptyAndNullTablesAnswerAsBefore() {
        assertEquals(Map.of(), TagEntry.parse("leaves").propertyPredicates());
        assertEquals(Map.of(), new TagEntry(new NamespacedId("minecraft", "leaves"), Map.of())
            .propertyPredicates());
        assertNull(new TagEntry(new NamespacedId("minecraft", "leaves"), null).propertyPredicates());
    }
}
