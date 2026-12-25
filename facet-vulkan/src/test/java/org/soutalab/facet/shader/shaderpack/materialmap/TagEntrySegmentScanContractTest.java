package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

// Perf seat 136: parse scans the colon/equals bounds in place instead of
// split(":", -1) plus a split("=", -1) per predicate field. These rows pin
// the field ruling the scan must keep: empty interior fields, the
// assignment-in-second-field default namespace, and every refusal shape.
class TagEntrySegmentScanContractTest {
    @Test
    void identifierFormsKeepTheirFields() {
        assertEquals(new TagEntry(new NamespacedId("minecraft", "leaves"), Map.of()),
            TagEntry.parse("leaves"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", ""), Map.of()),
            TagEntry.parse("%"));
        assertEquals(new TagEntry(new NamespacedId("forge", "ores/tin"), Map.of()),
            TagEntry.parse("%forge:ores/tin"));
        // An empty namespace field still means minecraft, an empty name
        // field stays empty: neither is dropped by the scan.
        assertEquals(new TagEntry(new NamespacedId("minecraft", "stone"), Map.of()),
            TagEntry.parse(":stone"));
        assertEquals(new TagEntry(new NamespacedId("forge", ""), Map.of("axis", "y")),
            TagEntry.parse("forge::axis=y"));
    }

    @Test
    void predicatesScanFromEitherIdentifierForm() {
        Map<String, String> predicates = Map.of("axis", "y,z", "waterlogged", "false");
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"), predicates),
            TagEntry.parse("%forge:logs:AXIS=Y,Z:Waterlogged=False"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), predicates),
            TagEntry.parse("%logs:AXIS=Y,Z:Waterlogged=False"));
        // An assignment as the second field is a predicate on an empty
        // default-namespace name, not a namespace.
        assertEquals(new TagEntry(new NamespacedId("minecraft", ""), Map.of("axis", "y")),
            TagEntry.parse(":axis=y"));
    }

    @Test
    void trailingColonRefusesInEveryForm() {
        for (String entry : new String[] {":", "logs:", "forge:logs:", "%forge:logs:axis=y:"}) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse(entry), entry);
            assertTrue(refused.getMessage().contains("A trailing ':' needs a field after it."),
                entry);
        }
    }

    @Test
    void malformedPredicateFieldsRefuseByName() {
        for (String field : new String[] {"", "broken", "=y", "axis=", "too=many=parts",
                "axis=,y", "axis=y,", "axis=y,,z"}) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse("forge:logs:" + field + ":waterlogged=false"), field);
            assertTrue(refused.getMessage().contains(
                "Malformed property filter '" + field + "'"), field);
        }
        // A repeated key refuses in any case, and an assignment in the
        // second field does not rescue a later malformed one.
        assertThrows(IllegalArgumentException.class,
            () -> TagEntry.parse("forge:logs:axis=y:AXIS=z"));
        assertThrows(IllegalArgumentException.class,
            () -> TagEntry.parse("logs:axis=y:broken"));
    }
}
