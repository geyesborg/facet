package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

class TagEntryNullIdContractTest {
    @Test
    void nullIdIsRefusedAtConstruction() {
        assertThrows(NullPointerException.class, () -> new TagEntry(null, Map.of()));
    }

    @Test
    void nullIdWithPredicatesIsRefusedAtConstruction() {
        assertThrows(NullPointerException.class,
            () -> new TagEntry(null, Map.of("axis", "y")));
    }

    @Test
    void identifiedEntriesAnswerAsBefore() {
        TagEntry entry = new TagEntry(new NamespacedId("minecraft", "leaves"), null);

        assertEquals(new NamespacedId("minecraft", "leaves"), entry.id());
        assertNull(entry.propertyPredicates());
        assertEquals(new NamespacedId("forge", "logs"),
            TagEntry.parse("%forge:logs:axis=y").id());
    }
}
