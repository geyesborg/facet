package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

// Perf seat 483: a leading '%' used to copy the whole entry before the
// id parts and predicate fields were cut out of that copy again. Parse
// now scans from the prefix offset in the original entry. These rows
// pin that the '%' never leaks into a field and every ruling the copy
// form made still stands.
class TagEntryPercentPrefixOffsetContractTest {
    @Test
    void percentFormsKeepTheirFields() {
        assertEquals(new TagEntry(new NamespacedId("minecraft", ""), Map.of()),
            TagEntry.parse("%"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "leaves"), Map.of()),
            TagEntry.parse("%leaves"));
        assertEquals(new TagEntry(new NamespacedId("forge", "ores/tin"), Map.of()),
            TagEntry.parse("%forge:ores/tin"));
        // Only the first '%' is the prefix; a second one is name text.
        assertEquals(new TagEntry(new NamespacedId("minecraft", "%leaves"), Map.of()),
            TagEntry.parse("%%leaves"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "stone"), Map.of()),
            TagEntry.parse("%:stone"));
        assertEquals(new TagEntry(new NamespacedId("forge", ""), Map.of("axis", "y")),
            TagEntry.parse("%forge::axis=y"));
    }

    @Test
    void percentPredicatesScanFromEitherIdentifierForm() {
        Map<String, String> predicates = Map.of("axis", "y,z", "waterlogged", "false");
        assertEquals(new TagEntry(new NamespacedId("forge", "logs"), predicates),
            TagEntry.parse("%forge:logs:AXIS=Y,Z:Waterlogged=False"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", "logs"), predicates),
            TagEntry.parse("%logs:AXIS=Y,Z:Waterlogged=False"));
        assertEquals(new TagEntry(new NamespacedId("minecraft", ""), Map.of("axis", "y")),
            TagEntry.parse("%:axis=y"));
    }

    @Test
    void percentRefusalsNameTheOriginalEntry() {
        for (String entry : new String[] {"%:", "%logs:", "%forge:logs:axis=y:"}) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse(entry), entry);
            assertTrue(refused.getMessage().contains("Malformed material tag '" + entry + "'"),
                entry);
            assertTrue(refused.getMessage().contains("A trailing ':' needs a field after it."),
                entry);
        }
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> TagEntry.parse("%forge:logs:broken"));
        assertTrue(refused.getMessage().contains(
            "Malformed property filter 'broken' in material tag '%forge:logs:broken'"));
        assertThrows(IllegalArgumentException.class,
            () -> TagEntry.parse("%forge:logs:axis=y:AXIS=z"));
        assertThrows(IllegalArgumentException.class, () -> TagEntry.parse(""));
    }
}
