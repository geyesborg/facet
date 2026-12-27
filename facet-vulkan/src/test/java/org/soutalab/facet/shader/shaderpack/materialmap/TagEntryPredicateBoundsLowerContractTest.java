package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

class TagEntryPredicateBoundsLowerContractTest {
    @Test
    void mixedCaseKeyAndValueLowerFromBounds() {
        assertEquals(Map.of("persistent", "false", "type", "dark_oak"),
            TagEntry.parse("%forge:logs:Persistent=False:TYPE=DARK_OAK").propertyPredicates());
        assertEquals(Map.of("axis", "y,z"),
            TagEntry.parse("%logs:AXIS=Y,Z").propertyPredicates());
        assertEquals(Map.of("axis", "y"),
            TagEntry.parse("%logs:axis=Y").propertyPredicates());
    }

    @Test
    void kelvinSignStillStaysDiffering() {
        assertEquals(Map.of("type", "dar\u212A_oak"),
            TagEntry.parse("%forge:logs:type=DAR\u212A_OAK").propertyPredicates());
        assertEquals(Map.of("bloc\u212Aed", "false"),
            TagEntry.parse("%forge:logs:BLOC\u212AED=FALSE").propertyPredicates());
    }

    @Test
    void commaRulesStillRefuseWholeEntry() {
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:axis=,y"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:axis=y,"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:axis=y,,z"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:axis="));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse("%forge:logs:=y"));
        assertThrows(IllegalArgumentException.class,
            () -> TagEntry.parse("%forge:logs:axis=y:AXIS=z"));
    }
}
