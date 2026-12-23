package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

class TagEntryKelvinSignPredicateContractTest {
    @Test
    void kelvinSpelledPredicateValueStaysDiffering() {
        Map<String, String> predicates = TagEntry.parse("%forge:logs:type=dar\u212A_oak").propertyPredicates();
        assertEquals(Map.of("type", "dar\u212A_oak"), predicates);
        assertFalse(predicates.containsValue("dark_oak"));
    }

    @Test
    void kelvinSpelledPredicateKeyStaysDiffering() {
        Map<String, String> predicates = TagEntry.parse("%forge:logs:bloc\u212Aed=false").propertyPredicates();
        assertEquals(Map.of("bloc\u212Aed", "false"), predicates);
        assertFalse(predicates.containsKey("blocked"));
    }

    @Test
    void plainAndMixedCasePredicatesAreUnchanged() {
        assertEquals(Map.of("persistent", "false", "type", "dark_oak"),
            TagEntry.parse("%forge:logs:Persistent=False:TYPE=DARK_OAK").propertyPredicates());
        assertEquals(Map.of("axis", "y,z"),
            TagEntry.parse("%logs:AXIS=Y,Z").propertyPredicates());
    }

    @Test
    void malformedPredicateStillRefusesWholeEntry() {
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:type="));
    }
}
