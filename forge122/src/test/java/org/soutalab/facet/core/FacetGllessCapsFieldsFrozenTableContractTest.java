package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The canonical capability field table is frozen: it is the set the
 * transformer completes a pruned {@code GLCapabilities} to, so a writable
 * array handed out by {@code capabilityFields()} would let any holder of
 * the clone-free reference rename or drop a field the completion then
 * never declares. The table is an unmodifiable list with the same 459
 * names in the same order, the accessor hands back that read-only list
 * itself (no clone), and the missing-field ruling keeps table order.
 */
class FacetGllessCapsFieldsFrozenTableContractTest {

    @Test
    void capabilityTableIsFrozenInOrder() {
        List<String> fields = FacetGllessCapsFieldsTransformer.capabilityFields();
        assertEquals(459, fields.size());
        assertEquals(459, new HashSet<>(fields).size(), "the canonical set has no duplicates");
        assertEquals("GL_3DFX_texture_compression_FXT1", fields.get(0));
        assertEquals("GL_APPLE_aux_depth_stencil", fields.get(34),
                "the first field the Android build prunes keeps its table seat");
        assertEquals("OpenGL46", fields.get(fields.size() - 1));
        assertSame(fields, FacetGllessCapsFieldsTransformer.capabilityFields(),
                "the frozen table is handed back itself, not cloned per call");
        assertFrozen(fields);
    }

    @Test
    void missingFieldsKeepTableOrder() {
        List<String> fields = FacetGllessCapsFieldsTransformer.capabilityFields();
        assertEquals(fields, FacetGllessCapsFieldsTransformer.missingCapabilityFields(Set.of()),
                "a class declaring nothing is missing the whole table, in order");
        assertTrue(FacetGllessCapsFieldsTransformer
                        .missingCapabilityFields(new HashSet<>(fields)).isEmpty(),
                "a class declaring the whole table is missing nothing");
        assertEquals(List.of(fields.get(1), fields.get(3)),
                FacetGllessCapsFieldsTransformer.missingCapabilityFields(
                        minus(fields, fields.get(1), fields.get(3))),
                "the missing ruling reports only the absent fields, in table order");
    }

    private static Set<String> minus(List<String> fields, String... absent) {
        Set<String> declared = new HashSet<>(fields);
        for (String name : absent) {
            declared.remove(name);
        }
        return declared;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void assertFrozen(List<?> list) {
        List raw = list;
        assertThrows(UnsupportedOperationException.class, () -> raw.add(null),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.set(0, null),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.remove(0),
                "the table must not shrink through a held reference");
    }
}
